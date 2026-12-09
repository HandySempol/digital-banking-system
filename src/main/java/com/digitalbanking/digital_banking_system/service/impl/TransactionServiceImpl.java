package com.digitalbanking.digital_banking_system.service.impl;

import com.digitalbanking.digital_banking_system.dto.request.DepositRequest;
import com.digitalbanking.digital_banking_system.dto.request.TransferRequest;
import com.digitalbanking.digital_banking_system.dto.request.WithdrawRequest;
import com.digitalbanking.digital_banking_system.dto.response.TransactionDTO;
import com.digitalbanking.digital_banking_system.entity.Account;
import com.digitalbanking.digital_banking_system.entity.Transaction;
import com.digitalbanking.digital_banking_system.entity.User;
import com.digitalbanking.digital_banking_system.enums.AccountStatus;
import com.digitalbanking.digital_banking_system.enums.TransactionStatus;
import com.digitalbanking.digital_banking_system.enums.TransactionType;
import com.digitalbanking.digital_banking_system.exception.AccountNotActiveException;
import com.digitalbanking.digital_banking_system.exception.InsufficientBalanceException;
import com.digitalbanking.digital_banking_system.exception.InvalidOperationException;
import com.digitalbanking.digital_banking_system.exception.ResourceNotFoundException;
import com.digitalbanking.digital_banking_system.mapper.TransactionMapper;
import com.digitalbanking.digital_banking_system.repository.AccountRepository;
import com.digitalbanking.digital_banking_system.repository.TransactionRepository;
import com.digitalbanking.digital_banking_system.service.AuditService;
import com.digitalbanking.digital_banking_system.service.TransactionService;
import com.digitalbanking.digital_banking_system.service.UserService;
import com.digitalbanking.digital_banking_system.sharding.CrossShardTransferExecutor;
import com.digitalbanking.digital_banking_system.sharding.ShardContextHolder;
import com.digitalbanking.digital_banking_system.sharding.ShardResolver;
import com.digitalbanking.digital_banking_system.util.AccountNumberGenerator;
import com.digitalbanking.digital_banking_system.util.TransactionReferenceGenerator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.OptionalInt;

@Service
@Transactional
public class TransactionServiceImpl implements TransactionService {

    private final TransactionRepository transactionRepository;
    private final AccountRepository accountRepository;
    private final UserService userService;
    private final TransactionMapper transactionMapper;
    private final TransactionReferenceGenerator referenceGenerator;
    private final AuditService auditService;

    private CrossShardTransferExecutor crossShardTransferExecutor;
    private TransactionTemplate transactionTemplate;

    public TransactionServiceImpl(TransactionRepository transactionRepository,
                                  AccountRepository accountRepository,
                                  UserService userService,
                                  TransactionMapper transactionMapper,
                                  TransactionReferenceGenerator referenceGenerator,
                                  AuditService auditService) {
        this.transactionRepository = transactionRepository;
        this.accountRepository = accountRepository;
        this.userService = userService;
        this.transactionMapper = transactionMapper;
        this.referenceGenerator = referenceGenerator;
        this.auditService = auditService;
    }

    @Autowired(required = false)
    public void configureSharding(CrossShardTransferExecutor crossShardTransferExecutor,
                                  PlatformTransactionManager transactionManager) {
        this.crossShardTransferExecutor = crossShardTransferExecutor;
        if (transactionManager != null) {
            this.transactionTemplate = new TransactionTemplate(transactionManager);
        }
    }

    @Override
    public TransactionDTO deposit(DepositRequest request) {
        ensureAccountShardContext(request.getAccountNumber());

        Account account = accountRepository.findByAccountNumberWithLock(request.getAccountNumber())
                .orElseThrow(() -> new ResourceNotFoundException("Account", "accountNumber", request.getAccountNumber()));

        validateAccountActive(account);
        validateAccountOwnership(account);

        account.credit(request.getAmount());

        Transaction transaction = Transaction.builder()
                .referenceId(referenceGenerator.generate())
                .type(TransactionType.DEPOSIT)
                .amount(request.getAmount())
                .toAccount(account)
                .toAccountNumberSnapshot(account.getAccountNumber())
                .status(TransactionStatus.COMPLETED)
                .description(request.getDescription() != null ? request.getDescription() : "Cash deposit")
                .balanceAfter(account.getBalance())
                .build();

        accountRepository.save(account);
        Transaction savedTransaction = transactionRepository.save(transaction);

        auditService.log("DEPOSIT", "Transaction", savedTransaction.getId(),
                null, "amount=" + request.getAmount() + ",account=" + request.getAccountNumber());

        return transactionMapper.toDTO(savedTransaction);
    }

    @Override
    public TransactionDTO withdraw(WithdrawRequest request) {
        ensureAccountShardContext(request.getAccountNumber());

        Account account = accountRepository.findByAccountNumberWithLock(request.getAccountNumber())
                .orElseThrow(() -> new ResourceNotFoundException("Account", "accountNumber", request.getAccountNumber()));

        validateAccountActive(account);
        validateAccountOwnership(account);

        if (!account.hasSufficientBalance(request.getAmount())) {
            throw new InsufficientBalanceException(
                    request.getAccountNumber(),
                    request.getAmount(),
                    account.getBalance()
            );
        }

        account.debit(request.getAmount());

        Transaction transaction = Transaction.builder()
                .referenceId(referenceGenerator.generate())
                .type(TransactionType.WITHDRAWAL)
                .amount(request.getAmount())
                .fromAccount(account)
                .fromAccountNumberSnapshot(account.getAccountNumber())
                .status(TransactionStatus.COMPLETED)
                .description(request.getDescription() != null ? request.getDescription() : "Cash withdrawal")
                .balanceAfter(account.getBalance())
                .build();

        accountRepository.save(account);
        Transaction savedTransaction = transactionRepository.save(transaction);

        auditService.log("WITHDRAWAL", "Transaction", savedTransaction.getId(),
                null, "amount=" + request.getAmount() + ",account=" + request.getAccountNumber());

        return transactionMapper.toDTO(savedTransaction);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public TransactionDTO transfer(TransferRequest request) {
        if (request.getFromAccountNumber().equals(request.getToAccountNumber())) {
            throw new InvalidOperationException("transfer", "Source and destination accounts cannot be the same");
        }

        if (crossShardTransferExecutor != null && crossShardTransferExecutor.isShardingEnabled()) {
            User currentUser = userService.getCurrentUserEntity();
            int userShard = currentUser.getId() != null
                    ? ShardResolver.shardForUserId(currentUser.getId(), crossShardTransferExecutor.getShardCount())
                    : 0;
            int fromShard = crossShardTransferExecutor.resolveAccountShard(request.getFromAccountNumber(), userShard);
            int toShard = crossShardTransferExecutor.resolveAccountShard(request.getToAccountNumber(), null);

            if (fromShard != toShard) {
                return crossShardTransferExecutor.executeCrossShardTransfer(request, currentUser, fromShard, toShard);
            }

            return ShardContextHolder.executeOnShard(fromShard, true, () -> {
                if (transactionTemplate != null) {
                    return transactionTemplate.execute(status -> executeSameShardTransfer(request));
                }
                return executeSameShardTransfer(request);
            });
        }

        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> executeSameShardTransfer(request));
        }
        return executeSameShardTransfer(request);
    }

    private TransactionDTO executeSameShardTransfer(TransferRequest request) {
        Account fromAccount = accountRepository.findByAccountNumberWithLock(request.getFromAccountNumber())
                .orElseThrow(() -> new ResourceNotFoundException("Account", "accountNumber", request.getFromAccountNumber()));

        Account toAccount = accountRepository.findByAccountNumberWithLock(request.getToAccountNumber())
                .orElseThrow(() -> new ResourceNotFoundException("Account", "accountNumber", request.getToAccountNumber()));

        validateAccountActive(fromAccount);
        validateAccountActive(toAccount);
        validateAccountOwnership(fromAccount);

        if (!fromAccount.hasSufficientBalance(request.getAmount())) {
            throw new InsufficientBalanceException(
                    request.getFromAccountNumber(),
                    request.getAmount(),
                    fromAccount.getBalance()
            );
        }

        fromAccount.debit(request.getAmount());
        toAccount.credit(request.getAmount());

        Transaction transaction = Transaction.builder()
                .referenceId(referenceGenerator.generate())
                .type(TransactionType.TRANSFER)
                .amount(request.getAmount())
                .fromAccount(fromAccount)
                .toAccount(toAccount)
                .fromAccountNumberSnapshot(fromAccount.getAccountNumber())
                .toAccountNumberSnapshot(toAccount.getAccountNumber())
                .status(TransactionStatus.COMPLETED)
                .description(request.getDescription() != null ? request.getDescription() : "Fund transfer")
                .balanceAfter(fromAccount.getBalance())
                .build();

        accountRepository.save(fromAccount);
        accountRepository.save(toAccount);
        Transaction savedTransaction = transactionRepository.save(transaction);

        auditService.log("TRANSFER", "Transaction", savedTransaction.getId(),
                null, "amount=" + request.getAmount() +
                        ",from=" + request.getFromAccountNumber() +
                        ",to=" + request.getToAccountNumber());

        return transactionMapper.toDTO(savedTransaction);
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionDTO getTransactionByReferenceId(String referenceId) {
        Transaction transaction = transactionRepository.findByReferenceId(referenceId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", "referenceId", referenceId));
        return transactionMapper.toDTO(transaction);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TransactionDTO> getTransactionsByAccountNumber(String accountNumber) {
        ensureAccountShardContext(accountNumber);
        Account account = accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new ResourceNotFoundException("Account", "accountNumber", accountNumber));
        validateAccountOwnership(account);

        List<Transaction> transactions = transactionRepository.findByAccount(account);
        return transactionMapper.toDTOList(transactions);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TransactionDTO> getTransactionsByAccountNumber(String accountNumber, Pageable pageable) {
        ensureAccountShardContext(accountNumber);
        Account account = accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new ResourceNotFoundException("Account", "accountNumber", accountNumber));
        validateAccountOwnership(account);

        return transactionRepository.findByAccount(account, pageable)
                .map(transactionMapper::toDTO);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TransactionDTO> getCurrentUserTransactions() {
        User currentUser = userService.getCurrentUserEntity();
        ShardContextHolder.setCurrentUserId(currentUser.getId());
        List<Transaction> transactions = transactionRepository.findByUserId(currentUser.getId());
        return transactionMapper.toDTOList(transactions);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<TransactionDTO> getCurrentUserTransactions(Pageable pageable) {
        User currentUser = userService.getCurrentUserEntity();
        ShardContextHolder.setCurrentUserId(currentUser.getId());
        return transactionRepository.findByUserId(currentUser.getId(), pageable)
                .map(transactionMapper::toDTO);
    }

    private void ensureAccountShardContext(String accountNumber) {
        if (ShardContextHolder.getCurrentShard() == null) {
            int count = crossShardTransferExecutor != null
                    ? crossShardTransferExecutor.getShardCount()
                    : ShardResolver.DEFAULT_SHARD_COUNT;
            OptionalInt extracted = AccountNumberGenerator.extractShard(accountNumber, count);
            extracted.ifPresent(ShardContextHolder::setCurrentShard);
        }
    }

    private void validateAccountActive(Account account) {
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountNotActiveException(account.getAccountNumber(), account.getStatus().name());
        }
    }

    private void validateAccountOwnership(Account account) {
        User currentUser = userService.getCurrentUserEntity();
        if (!account.getUser().getId().equals(currentUser.getId()) &&
                !currentUser.getRole().name().equals("ADMIN")) {
            throw new InvalidOperationException("access account", "You don't have access to this account");
        }
    }
}

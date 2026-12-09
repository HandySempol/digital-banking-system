package com.digitalbanking.digital_banking_system.sharding;

import com.digitalbanking.digital_banking_system.dto.request.TransferRequest;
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
import com.digitalbanking.digital_banking_system.util.AccountNumberGenerator;
import com.digitalbanking.digital_banking_system.util.TransactionReferenceGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * Coordinates fund transfers when sender and receiver live on different MySQL shards
 * (e.g., sender user_id mod 5 = 1 on Shard 2, receiver user_id mod 5 = 3 on Shard 4).
 * Uses isolated REQUIRES_NEW transactions per shard so ProxySQL binds each transaction
 * cleanly to its respective shard Primary, with compensating refund on failure.
 */
@Component
public class CrossShardTransferExecutor {

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final TransactionMapper transactionMapper;
    private final TransactionReferenceGenerator referenceGenerator;
    private final AuditService auditService;
    private final TransactionTemplate requiresNewTx;
    private final boolean shardingEnabled;
    private final int shardCount;

    public CrossShardTransferExecutor(
            AccountRepository accountRepository,
            TransactionRepository transactionRepository,
            TransactionMapper transactionMapper,
            TransactionReferenceGenerator referenceGenerator,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            @Value("${app.sharding.enabled:true}") boolean shardingEnabled,
            @Value("${app.sharding.count:5}") int shardCount) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.transactionMapper = transactionMapper;
        this.referenceGenerator = referenceGenerator;
        this.auditService = auditService;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.shardingEnabled = shardingEnabled;
        this.shardCount = shardCount > 0 ? shardCount : ShardResolver.DEFAULT_SHARD_COUNT;
    }

    public boolean isShardingEnabled() {
        return shardingEnabled;
    }

    public int getShardCount() {
        return shardCount;
    }

    public int resolveAccountShard(String accountNumber, Integer fallbackShard) {
        OptionalInt extracted = AccountNumberGenerator.extractShard(accountNumber, shardCount);
        if (extracted.isPresent()) {
            return extracted.getAsInt();
        }
        if (!shardingEnabled) {
            return fallbackShard != null ? fallbackShard : 0;
        }
        if (fallbackShard != null) {
            boolean existsOnFallback = Boolean.TRUE.equals(
                    ShardContextHolder.executeOnShard(fallbackShard, false,
                            () -> requiresNewTx.execute(status -> accountRepository.existsByAccountNumber(accountNumber))));
            if (existsOnFallback) {
                return fallbackShard;
            }
        }
        for (int shard = 0; shard < shardCount; shard++) {
            if (fallbackShard != null && shard == fallbackShard) {
                continue;
            }
            int probeShard = shard;
            boolean exists = Boolean.TRUE.equals(
                    ShardContextHolder.executeOnShard(probeShard, false,
                            () -> requiresNewTx.execute(status -> accountRepository.existsByAccountNumber(accountNumber))));
            if (exists) {
                return probeShard;
            }
        }
        throw new ResourceNotFoundException("Account", "accountNumber", accountNumber);
    }

    public Optional<Account> findAccountAcrossShards(String accountNumber, boolean readOnly) {
        OptionalInt extracted = AccountNumberGenerator.extractShard(accountNumber, shardCount);
        if (extracted.isPresent()) {
            return ShardContextHolder.executeOnShard(
                    extracted.getAsInt(), !readOnly, () -> accountRepository.findByAccountNumber(accountNumber));
        }
        Integer currentShard = ShardContextHolder.getCurrentShard();
        if (currentShard != null) {
            Optional<Account> local = ShardContextHolder.executeOnShard(
                    currentShard, !readOnly, () -> accountRepository.findByAccountNumber(accountNumber));
            if (local.isPresent()) {
                return local;
            }
        }
        for (int shard = 0; shard < shardCount; shard++) {
            if (currentShard != null && shard == currentShard) {
                continue;
            }
            Optional<Account> found = ShardContextHolder.executeOnShard(
                    shard, !readOnly, () -> accountRepository.findByAccountNumber(accountNumber));
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    public TransactionDTO executeCrossShardTransfer(TransferRequest request, User currentUser, int fromShard, int toShard) {
        String referenceId = referenceGenerator.generate();
        String description = request.getDescription() != null ? request.getDescription() : "Fund transfer";

        // Step 1: Debit sender on fromShard in an isolated REQUIRES_NEW transaction
        TransactionDTO senderTxDto = ShardContextHolder.executeOnShard(fromShard, true, () ->
                requiresNewTx.execute(status -> {
                    Account fromAccount = accountRepository.findByAccountNumberWithLock(request.getFromAccountNumber())
                            .orElseThrow(() -> new ResourceNotFoundException("Account", "accountNumber", request.getFromAccountNumber()));

                    if (fromAccount.getStatus() != AccountStatus.ACTIVE) {
                        throw new AccountNotActiveException(fromAccount.getAccountNumber(), fromAccount.getStatus().name());
                    }
                    if (!fromAccount.getUser().getId().equals(currentUser.getId())
                            && !currentUser.getRole().name().equals("ADMIN")) {
                        throw new InvalidOperationException("access account", "You don't have access to this account");
                    }
                    if (!fromAccount.hasSufficientBalance(request.getAmount())) {
                        throw new InsufficientBalanceException(
                                request.getFromAccountNumber(),
                                request.getAmount(),
                                fromAccount.getBalance()
                        );
                    }

                    fromAccount.debit(request.getAmount());
                    accountRepository.save(fromAccount);

                    Transaction outgoingTx = Transaction.builder()
                            .referenceId(referenceId)
                            .type(TransactionType.TRANSFER)
                            .amount(request.getAmount())
                            .fromAccount(fromAccount)
                            .toAccount(null)
                            .fromAccountNumberSnapshot(request.getFromAccountNumber())
                            .toAccountNumberSnapshot(request.getToAccountNumber())
                            .status(TransactionStatus.COMPLETED)
                            .description(description)
                            .balanceAfter(fromAccount.getBalance())
                            .build();

                    Transaction saved = transactionRepository.save(outgoingTx);
                    auditService.log(currentUser, "TRANSFER_OUT", "Transaction", saved.getId(),
                            null,
                            "amount=" + request.getAmount() + ",from=" + request.getFromAccountNumber() + ",to=" + request.getToAccountNumber(),
                            null);
                    return transactionMapper.toDTO(saved);
                })
        );

        // Step 2: Credit receiver on toShard in an isolated REQUIRES_NEW transaction
        try {
            ShardContextHolder.executeOnShard(toShard, true, () ->
                    requiresNewTx.execute(status -> {
                        Account toAccount = accountRepository.findByAccountNumberWithLock(request.getToAccountNumber())
                                .orElseThrow(() -> new ResourceNotFoundException("Account", "accountNumber", request.getToAccountNumber()));

                        if (toAccount.getStatus() != AccountStatus.ACTIVE) {
                            throw new AccountNotActiveException(toAccount.getAccountNumber(), toAccount.getStatus().name());
                        }

                        toAccount.credit(request.getAmount());
                        accountRepository.save(toAccount);

                        Transaction incomingTx = Transaction.builder()
                                .referenceId(referenceId + "-R")
                                .type(TransactionType.TRANSFER)
                                .amount(request.getAmount())
                                .fromAccount(null)
                                .toAccount(toAccount)
                                .fromAccountNumberSnapshot(request.getFromAccountNumber())
                                .toAccountNumberSnapshot(request.getToAccountNumber())
                                .status(TransactionStatus.COMPLETED)
                                .description(description)
                                .balanceAfter(toAccount.getBalance())
                                .build();

                        transactionRepository.save(incomingTx);
                        return null;
                    })
            );
        } catch (RuntimeException ex) {
            // Step 3: Compensating refund on fromShard if credit on toShard failed
            ShardContextHolder.executeOnShard(fromShard, true, () ->
                    requiresNewTx.execute(status -> {
                        accountRepository.findByAccountNumberWithLock(request.getFromAccountNumber()).ifPresent(acc -> {
                            acc.credit(request.getAmount());
                            accountRepository.save(acc);
                        });
                        transactionRepository.findByReferenceId(referenceId).ifPresent(tx -> {
                            tx.setStatus(TransactionStatus.FAILED);
                            transactionRepository.save(tx);
                        });
                        return null;
                    })
            );
            throw ex;
        }

        return senderTxDto;
    }
}

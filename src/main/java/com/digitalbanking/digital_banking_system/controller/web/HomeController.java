package com.digitalbanking.digital_banking_system.controller.web;

import com.digitalbanking.digital_banking_system.dto.response.AccountDTO;
import com.digitalbanking.digital_banking_system.dto.response.DashboardStatsDTO;
import com.digitalbanking.digital_banking_system.dto.response.TransactionDTO;
import com.digitalbanking.digital_banking_system.service.AccountService;
import com.digitalbanking.digital_banking_system.service.TransactionService;
import com.digitalbanking.digital_banking_system.service.UserService;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.math.BigDecimal;
import java.util.List;

@Controller
public class HomeController {

    private final UserService userService;
    private final AccountService accountService;
    private final TransactionService transactionService;

    public HomeController(UserService userService,
                          AccountService accountService,
                          TransactionService transactionService) {
        this.userService = userService;
        this.accountService = accountService;
        this.transactionService = transactionService;
    }

    @GetMapping("/")
    public String home(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()) {
            return "redirect:/dashboard";
        }
        return "redirect:/login";
    }

    @GetMapping("/login")
    public String login(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()) {
            return "redirect:/dashboard";
        }
        return "auth/login";
    }

    @GetMapping("/register")
    public String register(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()) {
            return "redirect:/dashboard";
        }
        return "auth/register";
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model) {
        List<AccountDTO> accounts = accountService.getCurrentUserAccounts();
        List<TransactionDTO> recentTransactions = transactionService
                .getCurrentUserTransactions(PageRequest.of(0, 5))
                .getContent();

        BigDecimal totalBalance = accounts.stream()
                .map(AccountDTO::getBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        DashboardStatsDTO stats = DashboardStatsDTO.builder()
                .totalAccounts(accounts.size())
                .totalBalance(totalBalance)
                .recentTransactionCount(recentTransactions.size())
                .build();

        model.addAttribute("user", userService.getCurrentUser());
        model.addAttribute("accounts", accounts);
        model.addAttribute("recentTransactions", recentTransactions);
        model.addAttribute("stats", stats);

        return "dashboard";
    }
}

package com.tradingjournal.platform.account;

import com.tradingjournal.platform.account.dto.CreateTradingAccountRequest;
import com.tradingjournal.platform.account.dto.TradingAccountResponse;
import com.tradingjournal.platform.account.dto.UpdateTradingAccountRequest;
import com.tradingjournal.platform.auth.User;
import com.tradingjournal.platform.auth.UserRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import com.tradingjournal.platform.config.AppSecurityProperties;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.mt5.Mt5Integration;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class TradingAccountService {

    private final TradingAccountRepository tradingAccountRepository;
    private final UserRepository userRepository;
    private final Mt5IntegrationRepository mt5IntegrationRepository;
    private final Mt5DealRepository mt5DealRepository;
    private final TokenHashUtil tokenHashUtil;
    private final AppSecurityProperties securityProperties;

    @Transactional(readOnly = true)
    public List<TradingAccountResponse> listAccounts(String userId) {
        return tradingAccountRepository.findAllByUserIdOrderByCreatedAtDesc(userId)
            .stream()
            .map(TradingAccountResponse::from)
            .toList();
    }

    @Transactional(readOnly = true)
    public TradingAccountResponse getAccount(String accountId, String userId) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
        return TradingAccountResponse.from(account);
    }

    @Transactional
    public TradingAccountResponse createAccount(String userId, CreateTradingAccountRequest request) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> BusinessException.notFound("User not found"));

        TradingAccount.SourceType sourceType = request.sourceType() != null
            ? request.sourceType()
            : TradingAccount.SourceType.MT5_SYNC;

        TradingAccount.AccountType accountType = request.accountType() != null
            ? request.accountType()
            : TradingAccount.AccountType.PERSONAL;

        String timezone = validateAndNormalizeTimezone(request.timezone());
        String currency = request.currency() != null && !request.currency().isBlank()
            ? request.currency().trim().toUpperCase(Locale.ROOT)
            : "USD";
        BigDecimal initialBalance = request.initialBalance() != null
            ? request.initialBalance()
            : BigDecimal.ZERO;

        String mt5Server = null;
        String mt5LoginHash = null;
        String mt5LoginMasked = null;

        if (sourceType == TradingAccount.SourceType.MT5_SYNC) {
            if (isBlank(request.mt5Server()) || isBlank(request.mt5Login())) {
                throw BusinessException.badRequest(
                    "MT5_IDENTITY_REQUIRED",
                    "MT5 server and login are required for MT5_SYNC accounts"
                );
            }
            mt5Server = request.mt5Server().trim();
            String rawLogin = request.mt5Login().trim();
            mt5LoginHash = tokenHashUtil.hmacSha256Hex(rawLogin, securityProperties.getMt5LoginPepper());
            mt5LoginMasked = tokenHashUtil.maskMt5Login(rawLogin);

            if (tradingAccountRepository.existsByUserIdAndMt5ServerAndMt5LoginHash(userId, mt5Server, mt5LoginHash)) {
                throw BusinessException.conflict(
                    "DUPLICATE_MT5_ACCOUNT",
                    "An MT5 account with the same server and login already exists"
                );
            }
        }

        // accountMode is intentionally left null until reported by the MT5 EA (ACCOUNT_MARGIN_MODE).
        TradingAccount account = TradingAccount.builder()
            .user(user)
            .accountName(request.accountName().trim())
            .brokerName(trimToNull(request.brokerName()))
            .mt5Server(mt5Server)
            .mt5LoginHash(mt5LoginHash)
            .mt5LoginMasked(mt5LoginMasked)
            .accountType(accountType)
            .sourceType(sourceType)
            .accountMode(null)
            .currency(currency)
            .timezone(timezone)
            .initialBalance(initialBalance)
            .currentBalance(initialBalance)
            .currentEquity(initialBalance)
            .accountStatus(TradingAccount.AccountStatus.ACTIVE)
            .build();

        return TradingAccountResponse.from(tradingAccountRepository.save(account));
    }

    @Transactional
    public TradingAccountResponse updateAccount(String accountId, String userId, UpdateTradingAccountRequest request) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        if (request.accountName() != null) {
            if (request.accountName().isBlank()) {
                throw BusinessException.badRequest("INVALID_ACCOUNT_NAME", "Account name cannot be blank");
            }
            account.setAccountName(request.accountName().trim());
        }

        if (request.brokerName() != null) {
            account.setBrokerName(trimToNull(request.brokerName()));
        }

        if (request.accountType() != null) {
            account.setAccountType(request.accountType());
        }

        if (request.currency() != null) {
            account.setCurrency(request.currency().trim().toUpperCase(Locale.ROOT));
        }

        if (request.timezone() != null) {
            account.setTimezone(validateAndNormalizeTimezone(request.timezone()));
        }

        if (request.initialBalance() != null) {
            account.setInitialBalance(request.initialBalance());
            boolean hasLiveMt5State = account.getAccountMode() != null
                || mt5DealRepository.existsByTradingAccountId(account.getId())
                || mt5IntegrationRepository.findByTradingAccountId(account.getId())
                    .map(integration -> integration.getLastHeartbeatAtUtc() != null)
                    .orElse(false);
            if (!hasLiveMt5State) {
                account.setCurrentBalance(request.initialBalance());
                account.setCurrentEquity(request.initialBalance());
            }
        }

        if (request.accountStatus() != null) {
            account.setAccountStatus(request.accountStatus());
        }

        boolean updatingMt5Identity = request.mt5Server() != null || request.mt5Login() != null;
        if (updatingMt5Identity) {
            if (account.getSourceType() != TradingAccount.SourceType.MT5_SYNC) {
                throw BusinessException.unprocessable(
                    "MANUAL_ACCOUNT_MT5_UNSUPPORTED",
                    "MT5 server/login cannot be set on a MANUAL account"
                );
            }
            String nextServer = request.mt5Server() != null ? request.mt5Server().trim() : account.getMt5Server();
            if (isBlank(nextServer)) {
                throw BusinessException.badRequest("MT5_SERVER_REQUIRED", "MT5 server cannot be blank");
            }

            String nextHash = account.getMt5LoginHash();
            String nextMasked = account.getMt5LoginMasked();
            if (request.mt5Login() != null) {
                if (request.mt5Login().isBlank()) {
                    throw BusinessException.badRequest("MT5_LOGIN_REQUIRED", "MT5 login cannot be blank");
                }
                String rawLogin = request.mt5Login().trim();
                nextHash = tokenHashUtil.hmacSha256Hex(rawLogin, securityProperties.getMt5LoginPepper());
                nextMasked = tokenHashUtil.maskMt5Login(rawLogin);
            }

            boolean identityChanged = !nextServer.equals(account.getMt5Server())
                || (nextHash != null && !nextHash.equals(account.getMt5LoginHash()));
            if (identityChanged
                && (account.getAccountMode() != null || mt5DealRepository.existsByTradingAccountId(account.getId()))) {
                throw BusinessException.conflict(
                    "MT5_IDENTITY_LOCKED",
                    "MT5 server and login cannot be changed after EA telemetry or deals have been synced"
                );
            }

            if (tradingAccountRepository.existsByUserIdAndMt5ServerAndMt5LoginHashAndIdNot(
                userId, nextServer, nextHash, account.getId()
            )) {
                throw BusinessException.conflict(
                    "DUPLICATE_MT5_ACCOUNT",
                    "An MT5 account with the same server and login already exists"
                );
            }

            account.setMt5Server(nextServer);
            account.setMt5LoginHash(nextHash);
            account.setMt5LoginMasked(nextMasked);
        }

        TradingAccount saved = tradingAccountRepository.save(account);
        if (saved.getAccountStatus() == TradingAccount.AccountStatus.ARCHIVED) {
            revokeAccountIntegration(saved.getId());
        }
        return TradingAccountResponse.from(saved);
    }

    @Transactional
    public void archiveAccount(String accountId, String userId) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        account.setAccountStatus(TradingAccount.AccountStatus.ARCHIVED);
        tradingAccountRepository.save(account);
        revokeAccountIntegration(account.getId());
    }

    private void revokeAccountIntegration(String accountId) {
        mt5IntegrationRepository.findByTradingAccountId(accountId).ifPresent(integration -> {
            if (integration.getConnectionStatus() != Mt5Integration.ConnectionStatus.REVOKED) {
                integration.setConnectionStatus(Mt5Integration.ConnectionStatus.REVOKED);
                integration.setTokenRevokedAtUtc(Instant.now());
                mt5IntegrationRepository.save(integration);
            }
        });
    }

    private String validateAndNormalizeTimezone(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return "UTC";
        }
        String trimmed = timezone.trim();
        try {
            return ZoneId.of(trimmed).getId();
        } catch (DateTimeException ex) {
            throw BusinessException.badRequest("INVALID_TIMEZONE", "Invalid IANA timezone: " + trimmed);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

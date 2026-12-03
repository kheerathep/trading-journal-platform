package com.tradingjournal.platform.mt5;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import com.tradingjournal.platform.mt5.dto.CreateMt5ConnectionRequest;
import com.tradingjournal.platform.mt5.dto.Mt5ConnectionResponse;
import com.tradingjournal.platform.mt5.dto.Mt5ConnectionTokenResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class Mt5ConnectionService {

    private static final int DEFAULT_IMPORT_DAYS = 90;

    private final Mt5IntegrationRepository mt5IntegrationRepository;
    private final TradingAccountRepository tradingAccountRepository;
    private final TokenHashUtil tokenHashUtil;

    @Transactional(readOnly = true)
    public List<Mt5ConnectionResponse> listConnections(String userId) {
        return mt5IntegrationRepository.findAllByUserIdOrderByCreatedAtDesc(userId)
            .stream()
            .map(Mt5ConnectionResponse::from)
            .toList();
    }

    @Transactional(readOnly = true)
    public Mt5ConnectionResponse getConnectionByAccount(String accountId, String userId) {
        Mt5Integration integration = mt5IntegrationRepository.findByTradingAccountIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("MT5 connection not found"));
        return Mt5ConnectionResponse.from(integration);
    }

    @Transactional
    public Mt5ConnectionTokenResponse createConnection(String userId, CreateMt5ConnectionRequest request) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(request.tradingAccountId(), userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        if (account.getSourceType() != TradingAccount.SourceType.MT5_SYNC) {
            throw BusinessException.unprocessable(
                "MANUAL_ACCOUNT_NOT_SYNCABLE",
                "MT5 integration can only be created for MT5_SYNC accounts"
            );
        }
        if (account.getAccountStatus() != TradingAccount.AccountStatus.ACTIVE) {
            throw BusinessException.unprocessable(
                "ACCOUNT_NOT_ACTIVE",
                "Cannot create MT5 integration for an archived account"
            );
        }

        if (mt5IntegrationRepository.findByTradingAccountId(account.getId()).isPresent()) {
            throw BusinessException.conflict(
                "MT5_INTEGRATION_ALREADY_EXISTS",
                "An MT5 integration already exists for this account; rotate the token instead"
            );
        }

        String rawToken = tokenHashUtil.generateRawIntegrationToken();
        String tokenHash = tokenHashUtil.sha256Hex(rawToken);
        String tokenPrefix = tokenHashUtil.extractTokenPrefix(rawToken);

        Mt5Integration integration = Mt5Integration.builder()
            .tradingAccount(account)
            .tokenHash(tokenHash)
            .tokenPrefix(tokenPrefix)
            .connectionStatus(Mt5Integration.ConnectionStatus.PENDING)
            .initialImportDays(request.initialImportDays() != null ? request.initialImportDays() : DEFAULT_IMPORT_DAYS)
            .build();

        Mt5Integration saved = mt5IntegrationRepository.save(integration);
        return new Mt5ConnectionTokenResponse(rawToken, Mt5ConnectionResponse.from(saved));
    }

    @Transactional
    public Mt5ConnectionTokenResponse rotateToken(String integrationId, String userId) {
        Mt5Integration integration = mt5IntegrationRepository.findByIdAndUserId(integrationId, userId)
            .orElseThrow(() -> BusinessException.notFound("MT5 connection not found"));

        if (integration.getTradingAccount().getAccountStatus() != TradingAccount.AccountStatus.ACTIVE) {
            throw BusinessException.unprocessable(
                "ACCOUNT_NOT_ACTIVE",
                "Cannot rotate MT5 token for an archived account"
            );
        }

        String rawToken = tokenHashUtil.generateRawIntegrationToken();
        integration.setTokenHash(tokenHashUtil.sha256Hex(rawToken));
        integration.setTokenPrefix(tokenHashUtil.extractTokenPrefix(rawToken));
        integration.setTokenRevokedAtUtc(null);
        integration.setConnectionStatus(Mt5Integration.ConnectionStatus.PENDING);

        Mt5Integration saved = mt5IntegrationRepository.save(integration);
        return new Mt5ConnectionTokenResponse(rawToken, Mt5ConnectionResponse.from(saved));
    }

    @Transactional
    public Mt5ConnectionResponse revokeToken(String integrationId, String userId) {
        Mt5Integration integration = mt5IntegrationRepository.findByIdAndUserId(integrationId, userId)
            .orElseThrow(() -> BusinessException.notFound("MT5 connection not found"));

        integration.setConnectionStatus(Mt5Integration.ConnectionStatus.REVOKED);
        integration.setTokenRevokedAtUtc(Instant.now());

        Mt5Integration saved = mt5IntegrationRepository.save(integration);
        return Mt5ConnectionResponse.from(saved);
    }
}

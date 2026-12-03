package com.tradingjournal.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.auth.User;
import com.tradingjournal.platform.mt5.Mt5Deal;
import com.tradingjournal.platform.mt5.Mt5Integration;
import com.tradingjournal.platform.trade.Trade;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class SchemaValidationIT {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
        .withCommand("--default-time-zone=+00:00", "--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci")
        .withEnv("TZ", "UTC");

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void flywayMigrationAppliesAllEightTablesAndHibernateValidatePasses() {
        assertThat(flyway.info().current()).isNotNull();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("3");

        List<String> tables = jdbcTemplate.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
            String.class
        );

        assertThat(tables).contains(
            "users",
            "password_reset_tokens",
            "trading_accounts",
            "mt5_integrations",
            "trades",
            "mt5_deals",
            "trade_deal_allocations",
            "risk_rules",
            "risk_alerts"
        );
    }

    @Test
    @Transactional
    void unsignedBigIntTicketsRoundTripUpToMaxUlongWithoutOverflow() {
        BigInteger maxUnsigned64 = new BigInteger("18446744073709551615");

        User user = User.builder()
            .email("spike@tradingjournal.test")
            .passwordHash("$2a$12$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234")
            .fullName("Spike Validator")
            .role(User.Role.USER)
            .status(User.Status.ACTIVE)
            .build();
        entityManager.persist(user);

        TradingAccount account = TradingAccount.builder()
            .user(user)
            .accountName("IC Markets Demo")
            .brokerName("IC Markets")
            .mt5Server("ICMarketsSC-Demo")
            .mt5LoginHash("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
            .mt5LoginMasked("****6789")
            .accountType(TradingAccount.AccountType.DEMO)
            .sourceType(TradingAccount.SourceType.MT5_SYNC)
            .currency("USD")
            .timezone("Asia/Bangkok")
            .initialBalance(new BigDecimal("10000.0000"))
            .currentBalance(new BigDecimal("10000.0000"))
            .currentEquity(new BigDecimal("10000.0000"))
            .build();
        entityManager.persist(account);

        Mt5Integration integration = Mt5Integration.builder()
            .tradingAccount(account)
            .tokenHash("fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210")
            .tokenPrefix("tj_live_")
            .lastSyncedDealTicket(maxUnsigned64)
            .build();
        entityManager.persist(integration);

        Mt5Deal deal = Mt5Deal.builder()
            .tradingAccount(account)
            .integration(integration)
            .externalDealTicket(maxUnsigned64)
            .externalOrderTicket(maxUnsigned64.subtract(BigInteger.ONE))
            .externalPositionId(maxUnsigned64.subtract(BigInteger.TWO))
            .symbol("XAUUSD")
            .dealType(Mt5Deal.DealType.BUY)
            .entryType(Mt5Deal.EntryType.IN)
            .tradingDeal(true)
            .volume(new BigDecimal("0.1000"))
            .price(new BigDecimal("2650.12000000"))
            .profit(BigDecimal.ZERO)
            .commission(new BigDecimal("-0.7000"))
            .swap(BigDecimal.ZERO)
            .fee(BigDecimal.ZERO)
            .magicNumber(maxUnsigned64)
            .dealTimeMsc(1732635000123L)
            .serverUtcOffsetSec(7200)
            .dealTimeUtc(Instant.parse("2026-11-26T15:30:00.123Z"))
            .build();
        entityManager.persist(deal);

        Trade trade = Trade.builder()
            .tradingAccount(account)
            .mt5PositionId(maxUnsigned64.subtract(BigInteger.TWO))
            .legNo(1)
            .sourceType(Trade.SourceType.MT5_SYNC)
            .symbol("XAUUSD")
            .direction(Trade.Direction.LONG)
            .status(Trade.Status.OPEN)
            .openedAtUtc(Instant.parse("2026-11-26T15:30:00.123Z"))
            .avgEntryPrice(new BigDecimal("2650.12000000"))
            .openedVolume(new BigDecimal("0.1000"))
            .remainingVolume(new BigDecimal("0.1000"))
            .build();
        entityManager.persist(trade);

        entityManager.flush();
        entityManager.clear();

        Mt5Deal reloaded = entityManager.find(Mt5Deal.class, deal.getId());
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getExternalDealTicket()).isEqualTo(maxUnsigned64);
        assertThat(reloaded.getMagicNumber()).isEqualTo(maxUnsigned64);

        // Verify raw MySQL DATETIME(3) stores exact ISO Gregorian year (2026), never Thai Buddhist Era (2569)
        Integer rawStoredYear = jdbcTemplate.queryForObject(
            "SELECT YEAR(deal_time_utc) FROM mt5_deals WHERE id = ?",
            Integer.class,
            deal.getId()
        );
        assertThat(rawStoredYear).isEqualTo(2026);
    }

    @Test
    void jacksonSerializesMoneyAsPlainStringWithoutScientificNotation() throws Exception {
        Map<String, Object> payload = Map.of(
            "money", new BigDecimal("1250.5000"),
            "strippedMoney", new BigDecimal("1000.0000").stripTrailingZeros(),
            "ticket", new BigInteger("18446744073709551615"),
            "cursorTimeMsc", 1732635000123L,
            "timestamp", Instant.parse("2026-11-26T15:30:00.123Z")
        );

        String json = objectMapper.writeValueAsString(payload);
        assertThat(json).contains("\"money\":\"1250.5000\"");
        assertThat(json).contains("\"strippedMoney\":\"1000\"");
        assertThat(json).doesNotContain("1E+3");
        assertThat(json).contains("\"ticket\":\"18446744073709551615\"");
        assertThat(json).contains("\"cursorTimeMsc\":\"1732635000123\"");
        assertThat(json).contains("\"timestamp\":\"2026-11-26T15:30:00.123Z\"");
    }
}

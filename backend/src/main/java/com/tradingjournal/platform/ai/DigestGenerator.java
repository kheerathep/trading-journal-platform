package com.tradingjournal.platform.ai;

import com.tradingjournal.platform.risk.RiskAlert;

public interface DigestGenerator {

    String mode();

    String generateAlertDigest(String tradingAccountId, RiskAlert alert);

    String generateAccountDigest(String tradingAccountId);

    String answerQuestion(String tradingAccountId, String question);
}

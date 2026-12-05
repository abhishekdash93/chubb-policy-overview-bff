package com.chubb.apac.policy.infrastructure.persistence;

import com.chubb.apac.policy.domain.model.Currency;
import com.chubb.apac.policy.domain.model.LineOfBusiness;
import java.math.BigDecimal;

/** Projection row for the premium-total GROUP BY query. */
record PremiumTotalRow(LineOfBusiness lineOfBusiness, Currency currency, BigDecimal total) {
}

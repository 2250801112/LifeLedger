package com.lifeledger.analysis.statistics;

import lombok.AllArgsConstructor;

import java.math.BigDecimal;

@AllArgsConstructor
final class Contribution {

    static final Contribution NONE = new Contribution(null, null, BigDecimal.ZERO, BigDecimal.ZERO);

    final String month;
    final Long categoryId;
    final BigDecimal income;
    final BigDecimal netExpense;
}

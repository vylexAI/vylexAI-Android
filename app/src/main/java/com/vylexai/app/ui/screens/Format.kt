package com.vylexai.app.ui.screens

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/** "24.38" for display (2 dp). */
internal fun formatBsaiAmount(amount: BigDecimal): String =
    amount.setScale(2, RoundingMode.HALF_UP).toPlainString()

/** "0.006" — 3 dp, for per-day figures where one task is 0.002 BSAI. */
internal fun formatBsaiPrecise(amount: BigDecimal): String =
    amount.setScale(PRECISE_BSAI_DECIMALS, RoundingMode.HALF_UP).toPlainString()

private const val PRECISE_BSAI_DECIMALS = 3

/** "1,284" — grouped thousands in US locale (works for all Western separators we care about). */
internal fun formatInt(value: Int): String =
    NumberFormat.getIntegerInstance(Locale.US).format(value)

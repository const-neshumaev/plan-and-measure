package com.planmeasure.units

import com.planmeasure.protocol.DistanceFrame
import com.planmeasure.protocol.FrameCodec
import java.math.BigDecimal
import java.math.RoundingMode

private const val MAX_LENGTH_TEXT_LENGTH = 64

/**
 * Conversion between the canonical length stored in documents and the unit shown to the user.
 *
 * The canonical form is decimal millimeters with up to [CANONICAL_SCALE] fraction digits. That
 * scale represents every supported unit and every value the rangefinder produces without loss, so
 * changing the unit of a document only changes one field and never rewrites or rounds the stored
 * measurements (ADR 0009).
 */
object Length {

    /** Nanometer precision: finer than the device and than any manually entered value. */
    const val CANONICAL_SCALE = 6

    /**
     * Technical limits that keep conversions and formatting bounded. They are much wider than
     * any useful building dimension and are not a domain limit.
     */
    private const val MAX_SAFE_INTEGER_DIGITS = 12
    private const val MAX_SAFE_SCALE = 64
    private const val MAX_SAFE_PRECISION = 64
    private val MAX_CANONICAL_MILLIMETERS = BigDecimal("1000000000")
    private val decimalPattern = Regex(
        """^[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]{1,3})?$""",
    )

    /**
     * Canonical text for [millimeters], without trailing zeros, or `null` when the value cannot
     * be converted without unbounded work or overflow.
     */
    fun canonical(millimeters: BigDecimal): String? {
        if (millimeters.signum() == 0) return "0"
        if (!isSafeOperand(millimeters)) return null
        val rounded = millimeters.setScale(CANONICAL_SCALE, RoundingMode.HALF_UP)
        if (rounded.abs() > MAX_CANONICAL_MILLIMETERS) return null
        return rounded.stripTrailingZeros().toPlainString()
    }

    /** Canonical millimeters of [value] entered in [unit], or `null` when it is unsafe. */
    fun toMillimeters(value: BigDecimal, unit: LengthUnit): String? {
        if (value.signum() == 0) return "0"
        if (!isSafeOperand(value)) return null
        return canonical(value.multiply(unit.millimeters))
    }

    /**
     * [millimetersText] formatted in [unit] with the precision that unit is displayed with.
     *
     * Rounding happens only here; the stored value stays exact. Damaged or oversized text is
     * returned unchanged when short, or bounded to 64 characters, so a damaged
     * document can still show something without laying out or parsing an unbounded value.
     */
    fun format(millimetersText: String, unit: LengthUnit): String {
        val millimeters = parseSafe(millimetersText) ?: return boundedText(millimetersText)
        if (millimeters.signum() == 0) return "0"
        return millimeters
            .divide(unit.millimeters, unit.displayDecimals, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
    }

    private fun parseSafe(text: String): BigDecimal? {
        if (text.length > MAX_LENGTH_TEXT_LENGTH || !decimalPattern.matches(text)) return null
        val value = text.toBigDecimalOrNull() ?: return null
        return value.takeIf(::isSafeOperand)
    }

    private fun isSafeOperand(value: BigDecimal): Boolean {
        if (value.signum() == 0) return true
        if (value.precision() > MAX_SAFE_PRECISION) return false
        val scale = value.scale()
        if (scale > MAX_SAFE_SCALE || scale < -MAX_SAFE_INTEGER_DIGITS) return false
        return value.precision() - scale <= MAX_SAFE_INTEGER_DIGITS
    }

    private fun boundedText(text: String): String =
        if (text.length <= MAX_LENGTH_TEXT_LENGTH) text else text.take(MAX_LENGTH_TEXT_LENGTH)
}

/** Canonical millimeters of a decoded reading, or `null` when it is invalid or out of range. */
fun DistanceFrame.toCanonicalMillimeters(): String? {
    if (!normalizedValue.isFinite() || normalizedValue < 0.0) return null
    val unit = unit.toLengthUnit() ?: return null
    if (normalizedText.length > MAX_LENGTH_TEXT_LENGTH) return null
    val value = normalizedText.toBigDecimalOrNull() ?: return null
    val canonical = Length.toMillimeters(value, unit) ?: return null
    val millimeters = canonical.toBigDecimalOrNull() ?: return null
    if (millimeters < FrameCodec.MIN_DISTANCE_MILLIMETERS ||
        millimeters > FrameCodec.MAX_DISTANCE_MILLIMETERS
    ) {
        return null
    }
    return canonical
}

/** Canonical millimeters of a decoded reading when it is positive, or `null` otherwise. */
fun DistanceFrame.toPositiveCanonicalMillimeters(): String? =
    toCanonicalMillimeters()?.takeIf { it.toBigDecimalOrNull()?.signum() == 1 }

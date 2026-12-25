package com.planmeasure.protocol

import java.math.BigDecimal
import java.math.RoundingMode

enum class DistanceUnit {
    METERS,
    FEET,
    INCHES,
    MILLIMETERS,
    UNKNOWN,
}

/** Layout of the numeric field; some firmwares place the decimal point incorrectly. */
enum class DistanceFormat {
    METERS,
    METERS_SHIFTED,
    FEET,
    FEET_INCHES,
    FEET_INCHES_QUOTE,
    INCHES_DECIMAL,
    INCHES_FRACTION,
    UNKNOWN,
}

/**
 * One frame received from characteristic 0xCBB1.
 *
 * The device mirrors what it shows on its display: an ASCII string padded with spaces
 * to 16 bytes, for example `D1.763m         ` or `D72.60ft        `.
 *
 * Only completed measurements are transmitted. Area, volume and Pythagoras results are
 * computed on the device and never sent; the app receives the individual distances.
 */
data class DistanceFrame(
    val raw: String,
    val prefix: Char,
    val format: DistanceFormat,
    val unit: DistanceUnit,
    val unitText: String,
    /** Numeric field exactly as printed, without the fraction: `1.763`, `8.28`, `?987.9`. */
    val valueText: String,
    /** Fraction without spaces, e.g. `5/8`; `null` when the frame has none. */
    val fractionText: String? = null,
    /** Value in [unit] with the firmware's decimal point shift corrected. */
    val normalizedValue: Double,
    /** Decimal text in [unit] used for storage; keeps the device precision. */
    val normalizedText: String,
) {

    /** Distance in millimeters, or `null` when the unit is unknown or the value is unusable. */
    val valueMm: Double?
        get() {
            if (!normalizedValue.isFinite() || normalizedValue < 0.0) return null
            val millimeters = when (unit) {
                DistanceUnit.METERS -> normalizedValue * 1000.0
                DistanceUnit.FEET -> normalizedValue * 304.8
                DistanceUnit.INCHES -> normalizedValue * 25.4
                DistanceUnit.MILLIMETERS -> normalizedValue
                DistanceUnit.UNKNOWN -> return null
            }
            return millimeters.takeIf {
                it.isFinite() && it in 0.0..FrameCodec.MAX_DISTANCE_MILLIMETERS.toDouble()
            }
        }
}

/**
 * Decodes notifications of `0xCBB1`.
 *
 * The device has seven unit modes: meters with three decimals, meters with two decimals,
 * feet, feet-inches (`ftin`), feet-inches with quotes (`' "`), decimal inches and inches
 * with a fraction. Three of them shift the decimal point to the right, and the inch modes
 * may pack the two leading digits into a single character. See `docs/protocol-research/protocol.md`.
 */
object FrameCodec {

    const val FRAME_LENGTH = 16

    /** Accepted distance range of `oem-cbbb-ascii-v1`, inclusive at both ends. */
    val MIN_DISTANCE_MILLIMETERS: BigDecimal = BigDecimal.ZERO
    val MAX_DISTANCE_MILLIMETERS: BigDecimal = BigDecimal("100000")

    private val metersToMillimeters = BigDecimal(1000)
    private val feetToMillimeters = BigDecimal("304.8")
    private val inchesToMillimeters = BigDecimal("25.4")
    private val allowedDenominators = setOf(2, 4, 8, 16)

    /**
     * A reduced fraction occupies the end of a 16-byte frame: one-digit denominators are padded
     * with a space (`1/ 8`), two-digit denominators are not (`13/16`).
     */
    private val fractionSuffixPattern = Regex(""" +([1-9][0-9]?)/( ?)([0-9]{1,2})$""")
    private val feetInchesPattern = Regex("""^D(0|[1-9][0-9]{0,2})\.([0-9]{2})ftin$""")
    private val quotePattern = Regex("""^D(0|[1-9][0-9]{0,2})'([0-9]{2})"$""")
    private val metersThreeDecimalsPattern = Regex("""^D(0|[1-9][0-9]{0,2})\.([0-9]{3})m$""")
    private val metersTwoDecimalsPattern = Regex("""^D(0|[1-9][0-9]{0,3})\.([0-9]{2})m$""")
    private val feetPattern = Regex("""^D(0|[1-9][0-9]{0,3})\.([0-9]{2})ft$""")

    /**
     * Decodes a notification payload. Returns `null` for placeholders such as `D---m`,
     * for unconfirmed variants, and for anything that does not look like a measurement.
     */
    fun decode(bytes: ByteArray): DistanceFrame? {
        if (bytes.size != FRAME_LENGTH) return null
        if (bytes.any { (it.toInt() and 0xFF) !in 0x20..0x7E }) return null
        val raw = String(bytes, Charsets.US_ASCII)
        if (raw[0] != 'D') return null

        val trimmed = raw.trimEnd(' ')
        if (trimmed.isEmpty()) return null

        val hasFraction = trimmed.last() in '0'..'9'
        var base = trimmed
        var fraction: Fraction? = null
        if (hasFraction) {
            // Fraction frames are pinned to the right edge; spaces after the fraction are invalid.
            if (trimmed.length != FRAME_LENGTH) return null
            val match = fractionSuffixPattern.find(trimmed) ?: return null
            if (match.range.last != trimmed.lastIndex) return null
            fraction = parseFraction(match) ?: return null
            base = trimmed.substring(0, match.range.first)
        }

        quotePattern.matchEntire(base)?.let { match ->
            val feet = match.groupValues[1].toIntOrNull() ?: return null
            val inches = match.groupValues[2].toIntOrNull() ?: return null
            return feetInchesFrame(
                raw = raw,
                valueText = base.substring(1),
                unitText = "' \"",
                feet = feet,
                inches = inches,
                fraction = fraction,
                format = DistanceFormat.FEET_INCHES_QUOTE,
            )
        }

        feetInchesPattern.matchEntire(base)?.let { match ->
            val feet = match.groupValues[1].toIntOrNull() ?: return null
            val inches = match.groupValues[2].toIntOrNull() ?: return null
            return feetInchesFrame(
                raw = raw,
                valueText = base.substring(1, base.length - 4),
                unitText = "ftin",
                feet = feet,
                inches = inches,
                fraction = fraction,
                format = DistanceFormat.FEET_INCHES,
            )
        }

        if (base.endsWith("in")) {
            val rawNumber = base.substring(1, base.length - 2)
            return if (fraction != null) {
                inchesFractionFrame(raw, rawNumber, fraction)
            } else {
                when {
                    rawNumber.contains('.') -> inchesDecimalFrame(raw, rawNumber)
                    else -> inchesWithoutFractionFrame(raw, rawNumber)
                }
            }
        }

        if (fraction != null) return null

        feetPattern.matchEntire(base)?.let { match ->
            val number = "${match.groupValues[1]}.${match.groupValues[2]}"
            return shiftedFrame(
                raw = raw,
                valueText = number,
                number = number,
                unitText = "ft",
                unit = DistanceUnit.FEET,
                format = DistanceFormat.FEET,
                shift = 1,
            )
        }

        metersThreeDecimalsPattern.matchEntire(base)?.let { match ->
            val number = "${match.groupValues[1]}.${match.groupValues[2]}"
            return plainFrame(
                raw = raw,
                valueText = number,
                number = number,
                unitText = "m",
                unit = DistanceUnit.METERS,
                format = DistanceFormat.METERS,
            )
        }

        metersTwoDecimalsPattern.matchEntire(base)?.let { match ->
            val number = "${match.groupValues[1]}.${match.groupValues[2]}"
            return shiftedFrame(
                raw = raw,
                valueText = number,
                number = number,
                unitText = "m",
                unit = DistanceUnit.METERS,
                format = DistanceFormat.METERS_SHIFTED,
                shift = 1,
            )
        }

        return null
    }

    fun unitOf(text: String): DistanceUnit = when (text.lowercase()) {
        "m" -> DistanceUnit.METERS
        "ft" -> DistanceUnit.FEET
        "ftin" -> DistanceUnit.FEET
        "in" -> DistanceUnit.INCHES
        else -> DistanceUnit.UNKNOWN
    }

    private fun plainFrame(
        raw: String,
        valueText: String,
        number: String,
        unitText: String,
        unit: DistanceUnit,
        format: DistanceFormat,
    ): DistanceFrame? {
        val value = number.toBigDecimalOrNull() ?: return null
        if (!isWithinRange(value, unit)) return null
        return DistanceFrame(
            raw = raw,
            prefix = 'D',
            format = format,
            unit = unit,
            unitText = unitText,
            valueText = valueText,
            normalizedValue = value.toDouble(),
            normalizedText = number,
        )
    }

    private fun shiftedFrame(
        raw: String,
        valueText: String,
        number: String,
        unitText: String,
        unit: DistanceUnit,
        format: DistanceFormat,
        shift: Int,
    ): DistanceFrame? {
        val value = number.toBigDecimalOrNull() ?: return null
        val normalized = value.movePointLeft(shift).stripTrailingZeros()
        if (!isWithinRange(normalized, unit)) return null
        return DistanceFrame(
            raw = raw,
            prefix = 'D',
            format = format,
            unit = unit,
            unitText = unitText,
            valueText = valueText,
            normalizedValue = normalized.toDouble(),
            normalizedText = normalized.toPlainString(),
        )
    }

    /** Decimal inches are printed as the value multiplied by 100 with one decimal. */
    private fun inchesDecimalFrame(
        raw: String,
        rawNumber: String,
    ): DistanceFrame? {
        val number = parseDecimalInchesNumber(rawNumber) ?: return null
        val normalized = number.movePointLeft(2).stripTrailingZeros()
        if (!isWithinRange(normalized, DistanceUnit.INCHES)) return null
        return DistanceFrame(
            raw = raw,
            prefix = 'D',
            format = DistanceFormat.INCHES_DECIMAL,
            unit = DistanceUnit.INCHES,
            unitText = "in",
            valueText = rawNumber,
            normalizedValue = normalized.toDouble(),
            normalizedText = normalized.toPlainString(),
        )
    }

    /**
     * A fractional-inch frame with no fraction (seen as `1435 in` on the display, no BLE capture):
     * the whole inches may still carry the three zero placeholders.
     */
    private fun inchesWithoutFractionFrame(
        raw: String,
        rawNumber: String,
    ): DistanceFrame? {
        val whole = parseFractionalInchesWhole(rawNumber, hasFraction = false) ?: return null
        if (!isWithinRange(whole, DistanceUnit.INCHES)) return null
        return DistanceFrame(
            raw = raw,
            prefix = 'D',
            format = DistanceFormat.INCHES_FRACTION,
            unit = DistanceUnit.INCHES,
            unitText = "in",
            valueText = rawNumber,
            normalizedValue = whole.toDouble(),
            normalizedText = whole.toPlainString(),
        )
    }

    /**
     * The fractional inch layout prints whole inches followed by three zero placeholders,
     * for example `32000in    5/ 8` is `32 5/8 in`.
     */
    private fun inchesFractionFrame(
        raw: String,
        rawNumber: String,
        fraction: Fraction,
    ): DistanceFrame? {
        val whole = parseFractionalInchesWhole(rawNumber, hasFraction = true) ?: return null
        val normalized = whole.add(fraction.value)
            .setScale(4, RoundingMode.HALF_UP)
            .stripTrailingZeros()
        if (!isWithinRange(normalized, DistanceUnit.INCHES)) return null
        return DistanceFrame(
            raw = raw,
            prefix = 'D',
            format = DistanceFormat.INCHES_FRACTION,
            unit = DistanceUnit.INCHES,
            unitText = "in",
            valueText = rawNumber,
            fractionText = fraction.text,
            normalizedValue = normalized.toDouble(),
            normalizedText = normalized.toPlainString(),
        )
    }

    private fun feetInchesFrame(
        raw: String,
        valueText: String,
        unitText: String,
        feet: Int,
        inches: Int,
        fraction: Fraction?,
        format: DistanceFormat,
    ): DistanceFrame? {
        if (inches !in 0..11) return null
        val inchPart = BigDecimal(inches).add(fraction?.value ?: BigDecimal.ZERO)
        val normalized = BigDecimal(feet)
            .add(inchPart.divide(BigDecimal(12), 6, RoundingMode.HALF_UP))
            .setScale(4, RoundingMode.HALF_UP)
            .stripTrailingZeros()
        if (!isWithinRange(normalized, DistanceUnit.FEET)) return null
        return DistanceFrame(
            raw = raw,
            prefix = 'D',
            format = format,
            unit = DistanceUnit.FEET,
            unitText = unitText,
            valueText = valueText,
            fractionText = fraction?.text,
            normalizedValue = normalized.toDouble(),
            normalizedText = normalized.toPlainString(),
        )
    }

    private data class Fraction(val text: String, val value: BigDecimal)

    private fun parseFraction(match: MatchResult): Fraction? {
        val numeratorText = match.groupValues[1]
        val denominatorSpace = match.groupValues[2]
        val denominatorText = match.groupValues[3]
        if ((denominatorText.length == 1) != (denominatorSpace.length == 1)) return null
        val numerator = numeratorText.toIntOrNull() ?: return null
        val denominator = denominatorText.toIntOrNull() ?: return null
        if (denominatorText != denominator.toString()) return null
        if (denominator !in allowedDenominators) return null
        if (numerator !in 1 until denominator) return null
        if (greatestCommonDivisor(numerator, denominator) != 1) return null
        val value = BigDecimal(numerator).divide(BigDecimal(denominator), 4, RoundingMode.HALF_UP)
        return Fraction("$numerator/$denominator", value)
    }

    private fun greatestCommonDivisor(first: Int, second: Int): Int {
        var a = first
        var b = second
        while (b != 0) {
            val remainder = a % b
            a = b
            b = remainder
        }
        return a
    }

    /**
     * The firmware packs the first two digits of a long inch value into one character:
     * `code = '0' + firstTwoDigits`. Printable packed codes `:` through `~` are accepted; the
     * decoded value still has to pass the range check. Normal leading digits stay unchanged.
     */
    private fun expandLeadingDigits(text: String): Pair<String, Boolean>? {
        if (text.isEmpty()) return null
        val first = text[0]
        if (first in '0'..'9') return text to false
        if (first !in ':'..'~') return null
        val packed = first.code - '0'.code
        return packed.toString() + text.substring(1) to true
    }

    private fun parseDecimalInchesNumber(rawNumber: String): BigDecimal? {
        val (expanded, packed) = expandLeadingDigits(rawNumber) ?: return null
        val parts = expanded.split('.')
        if (parts.size != 2) return null
        val integerPart = parts[0]
        val fractionDigit = parts[1]
        if (fractionDigit.length != 1 || fractionDigit[0] !in '0'..'9') return null
        if (packed) {
            if (integerPart.length !in 5..6 || integerPart[0] !in '1'..'9') return null
        } else if (!isPlainUnsignedInteger(integerPart, maxDigits = 4)) {
            return null
        }
        if (!integerPart.all { it in '0'..'9' }) return null
        return BigDecimal("$integerPart.$fractionDigit")
    }

    private fun parseFractionalInchesWhole(rawNumber: String, hasFraction: Boolean): BigDecimal? {
        if (rawNumber.isEmpty() || rawNumber.any { it !in '0'..'9' && it !in ':'..'~' }) return null
        val (expanded, packed) = expandLeadingDigits(rawNumber) ?: return null
        if (!expanded.all { it in '0'..'9' }) return null
        val wholeText = if (hasFraction) {
            if (packed && expanded.length < 6) return null
            if (!packed && expanded.length !in 4..5) return null
            if (!expanded.endsWith("000")) return null
            expanded.dropLast(3)
        } else {
            if (packed && expanded.length < 6) return null
            if (expanded.length >= 4 && expanded.endsWith("000")) expanded.dropLast(3) else expanded
        }
        if (!isPlainUnsignedInteger(wholeText, maxDigits = 7)) return null
        return wholeText.toBigDecimalOrNull()
    }

    private fun isPlainUnsignedInteger(text: String, maxDigits: Int): Boolean {
        if (text == "0") return true
        if (text.isEmpty() || text.length > maxDigits) return false
        if (text[0] !in '1'..'9') return false
        return text.all { it in '0'..'9' }
    }

    private fun isWithinRange(value: BigDecimal, unit: DistanceUnit): Boolean {
        if (value.signum() < 0) return false
        val factor = when (unit) {
            DistanceUnit.METERS -> metersToMillimeters
            DistanceUnit.FEET -> feetToMillimeters
            DistanceUnit.INCHES -> inchesToMillimeters
            DistanceUnit.MILLIMETERS -> BigDecimal.ONE
            DistanceUnit.UNKNOWN -> return false
        }
        val millimeters = value.multiply(factor)
        return millimeters >= MIN_DISTANCE_MILLIMETERS &&
            millimeters <= MAX_DISTANCE_MILLIMETERS
    }
}

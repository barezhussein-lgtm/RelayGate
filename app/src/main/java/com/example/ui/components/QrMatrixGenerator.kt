package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code encoder (Byte mode, Error Correction Level L, Versions 1..6)
 * with zero external dependencies, rendered natively via Jetpack Compose Canvas.
 * Supports up to 134 UTF-8 bytes — ideal for local RelayGate setup & PAC URLs.
 */
object QrMatrixGenerator {

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val dataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val numBlocks: Int,
        val alignmentCenters: IntArray
    )

    // ISO/IEC 18004 ECC Level L specs for versions 1..6
    private val VERSION_SPECS = arrayOf(
        VersionSpec(1, 21, 19, 7, 1, intArrayOf()),
        VersionSpec(2, 25, 34, 10, 1, intArrayOf(6, 18)),
        VersionSpec(3, 29, 55, 15, 1, intArrayOf(6, 22)),
        VersionSpec(4, 33, 80, 20, 1, intArrayOf(6, 26)),
        VersionSpec(5, 37, 108, 26, 1, intArrayOf(6, 30)),
        VersionSpec(6, 41, 136, 18, 2, intArrayOf(6, 34))
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) {
                x = x xor 0x11D
            }
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    /**
     * Generates a square boolean matrix (true = dark module) for the given text.
     */
    fun encode(text: String): Array<BooleanArray> {
        val rawBytes = text.toByteArray(Charsets.UTF_8)
        val spec = VERSION_SPECS.firstOrNull { rawBytes.size + 2 <= it.dataCodewords }
            ?: VERSION_SPECS.last()
        val payloadBytes = if (rawBytes.size + 2 <= spec.dataCodewords) {
            rawBytes
        } else {
            rawBytes.copyOf(spec.dataCodewords - 2)
        }

        // 1. Build bit stream: Mode 0100 (Byte), 8-bit char count, payload, terminator, pad
        val bits = ArrayList<Boolean>(spec.dataCodewords * 8)
        appendBits(bits, 0b0100, 4)
        appendBits(bits, payloadBytes.size, 8)
        for (b in payloadBytes) {
            appendBits(bits, b.toInt() and 0xFF, 8)
        }
        val capacityBits = spec.dataCodewords * 8
        val terminator = minOf(4, capacityBits - bits.size)
        appendBits(bits, 0, terminator)
        while (bits.size % 8 != 0) bits.add(false)

        val dataCodewords = ByteArray(spec.dataCodewords)
        var cwIdx = 0
        var i = 0
        while (i < bits.size && cwIdx < dataCodewords.size) {
            var value = 0
            for (b in 0 until 8) {
                value = (value shl 1) or if (bits[i + b]) 1 else 0
            }
            dataCodewords[cwIdx++] = value.toByte()
            i += 8
        }
        var padToggle = true
        while (cwIdx < dataCodewords.size) {
            dataCodewords[cwIdx++] = (if (padToggle) 0xEC else 0x11).toByte()
            padToggle = !padToggle
        }

        // 2. Reed-Solomon ECC & block interleaving
        val allCodewords = addErrorCorrectionAndInterleave(dataCodewords, spec)

        // 3. Place function patterns and data modules
        val n = spec.size
        val modules = Array(n) { BooleanArray(n) }
        val isFunction = Array(n) { BooleanArray(n) }

        drawFunctionPatterns(spec, modules, isFunction)
        drawCodewords(allCodewords, modules, isFunction)

        // 4. Select lowest-penalty mask (0..7)
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestMatrix = modules
        for (mask in 0 until 8) {
            val candidate = Array(n) { r -> modules[r].copyOf() }
            applyMask(candidate, isFunction, mask)
            drawFormatBits(candidate, mask)
            val penalty = computePenalty(candidate)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestMatrix = candidate
            }
        }
        drawFormatBits(bestMatrix, bestMask)
        return bestMatrix
    }

    private fun appendBits(bits: MutableList<Boolean>, value: Int, bitCount: Int) {
        for (shift in bitCount - 1 downTo 0) {
            bits.add(((value shr shift) and 1) != 0)
        }
    }

    private fun addErrorCorrectionAndInterleave(data: ByteArray, spec: VersionSpec): ByteArray {
        val blockSize = spec.dataCodewords / spec.numBlocks
        val dataBlocks = Array(spec.numBlocks) { b ->
            data.copyOfRange(b * blockSize, (b + 1) * blockSize)
        }
        val ecBlocks = Array(spec.numBlocks) { b ->
            reedSolomonRemainder(dataBlocks[b], spec.ecCodewordsPerBlock)
        }
        val out = ByteArray(spec.dataCodewords + spec.ecCodewordsPerBlock * spec.numBlocks)
        var pos = 0
        for (col in 0 until blockSize) {
            for (b in 0 until spec.numBlocks) {
                out[pos++] = dataBlocks[b][col]
            }
        }
        for (col in 0 until spec.ecCodewordsPerBlock) {
            for (b in 0 until spec.numBlocks) {
                out[pos++] = ecBlocks[b][col]
            }
        }
        return out
    }

    private fun reedSolomonRemainder(data: ByteArray, degree: Int): ByteArray {
        val gen = reedSolomonGenerator(degree)
        val result = IntArray(degree)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor result[0]
            System.arraycopy(result, 1, result, 0, degree - 1)
            result[degree - 1] = 0
            if (factor != 0) {
                for (i in 0 until degree) {
                    result[i] = result[i] xor gfMul(gen[i], factor)
                }
            }
        }
        return ByteArray(degree) { idx -> result[idx].toByte() }
    }

    private fun reedSolomonGenerator(degree: Int): IntArray {
        val poly = IntArray(degree)
        poly[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) {
                poly[j] = gfMul(poly[j], root)
                if (j + 1 < degree) {
                    poly[j] = poly[j] xor poly[j + 1]
                }
            }
            root = gfMul(root, 0x02)
        }
        return poly
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun drawFunctionPatterns(
        spec: VersionSpec,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val n = spec.size
        // Timing patterns
        for (i in 0 until n) {
            setFunction(modules, isFunction, 6, i, i % 2 == 0)
            setFunction(modules, isFunction, i, 6, i % 2 == 0)
        }
        // Three finder patterns + separators
        drawFinder(modules, isFunction, 3, 3)
        drawFinder(modules, isFunction, n - 4, 3)
        drawFinder(modules, isFunction, 3, n - 4)

        // Alignment patterns (versions >= 2)
        val centers = spec.alignmentCenters
        for (r in centers) {
            for (c in centers) {
                if ((r == 6 && c == 6) ||
                    (r == 6 && c == centers.last()) ||
                    (r == centers.last() && c == 6)
                ) continue
                drawAlignment(modules, isFunction, c, r)
            }
        }

        // Reserve format information areas (populated after masking)
        for (i in 0..8) {
            if (i != 6) {
                setFunction(modules, isFunction, 8, i, false)
                setFunction(modules, isFunction, i, 8, false)
            }
        }
        for (i in n - 8 until n) {
            setFunction(modules, isFunction, 8, i, false)
            setFunction(modules, isFunction, i, 8, false)
        }
        // Dark module
        setFunction(modules, isFunction, 8, n - 8, true)
    }

    private fun drawFinder(
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        cx: Int,
        cy: Int
    ) {
        val n = modules.size
        for (dy in -4..4) {
            for (dx in -4..4) {
                val x = cx + dx
                val y = cy + dy
                if (x in 0 until n && y in 0 until n) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    val dark = dist != 2 && dist != 4
                    setFunction(modules, isFunction, x, y, dark)
                }
            }
        }
    }

    private fun drawAlignment(
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        cx: Int,
        cy: Int
    ) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                setFunction(modules, isFunction, cx + dx, cy + dy, dist != 1)
            }
        }
    }

    private fun setFunction(
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        x: Int,
        y: Int,
        dark: Boolean
    ) {
        modules[y][x] = dark
        isFunction[y][x] = true
    }

    private fun drawCodewords(
        codewords: ByteArray,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val n = modules.size
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var right = n - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until n) {
                val y = if (((right + 1) and 2) == 0) n - 1 - vert else vert
                for (j in 0 until 2) {
                    val x = right - j
                    if (!isFunction[y][x]) {
                        val dark = if (bitIdx < totalBits) {
                            ((codewords[bitIdx ushr 3].toInt() ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        modules[y][x] = dark
                        bitIdx++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        mask: Int
    ) {
        val n = modules.size
        for (y in 0 until n) {
            for (x in 0 until n) {
                if (isFunction[y][x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                }
                if (invert) {
                    modules[y][x] = !modules[y][x]
                }
            }
        }
    }

    private fun drawFormatBits(modules: Array<BooleanArray>, mask: Int) {
        val n = modules.size
        // ECC Level L format indicator = 01 (bits 4..3), mask = bits 2..0
        val data = (0b01 shl 3) or (mask and 0x07)
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor (((rem ushr 9) and 1) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) {
            modules[i][8] = ((bits ushr i) and 1) != 0
        }
        modules[7][8] = ((bits ushr 6) and 1) != 0
        modules[8][8] = ((bits ushr 7) and 1) != 0
        modules[8][7] = ((bits ushr 8) and 1) != 0
        for (i in 9..14) {
            modules[8][14 - i] = ((bits ushr i) and 1) != 0
        }

        for (i in 0..7) {
            modules[8][n - 1 - i] = ((bits ushr i) and 1) != 0
        }
        for (i in 8..14) {
            modules[n - 15 + i][8] = ((bits ushr i) and 1) != 0
        }
        modules[n - 8][8] = true
    }

    private fun computePenalty(modules: Array<BooleanArray>): Int {
        val n = modules.size
        var penalty = 0
        // Adjacent modules in rows/columns
        for (y in 0 until n) {
            var runColor = modules[y][0]
            var runLen = 1
            for (x in 1 until n) {
                if (modules[y][x] == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = modules[y][x]
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until n) {
            var runColor = modules[0][x]
            var runLen = 1
            for (y in 1 until n) {
                if (modules[y][x] == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = modules[y][x]
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        // 2x2 blocks
        for (y in 0 until n - 1) {
            for (x in 0 until n - 1) {
                val c = modules[y][x]
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1]) {
                    penalty += 3
                }
            }
        }
        return penalty
    }
}

@Composable
fun QrCodeCanvas(
    content: String,
    contentDescriptionText: String,
    size: Dp = 152.dp,
    modifier: Modifier = Modifier
) {
    val matrix = remember(content) { QrMatrixGenerator.encode(content) }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .padding(10.dp)
            .semantics { contentDescription = contentDescriptionText }
    ) {
        Canvas(modifier = Modifier.size(size - 20.dp)) {
            val moduleCount = matrix.size
            if (moduleCount <= 0) return@Canvas
            val cellSize = this.size.minDimension / moduleCount.toFloat()
            val darkColor = Color(0xFF0B0F14)
            for (y in 0 until moduleCount) {
                val row = matrix[y]
                for (x in 0 until moduleCount) {
                    if (row[x]) {
                        drawRect(
                            color = darkColor,
                            topLeft = Offset(x * cellSize, y * cellSize),
                            size = Size(cellSize + 0.5f, cellSize + 0.5f)
                        )
                    }
                }
            }
        }
    }
}

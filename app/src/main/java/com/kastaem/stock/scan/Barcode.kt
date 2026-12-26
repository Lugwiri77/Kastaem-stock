package com.kastaem.stock.scan

/**
 * Barcodes drawn as SVG for labels: EAN-13 (and UPC-A, EAN-8) for valid numeric product
 * codes, Code 128 for anything else. The same encoder as the desktop's `lib/barcode.ts`,
 * so a label printed from either scans the same. Plain Kotlin, tested on the JVM.
 */
object Barcode {
    private val L = listOf("0001101", "0011001", "0010011", "0111101", "0100011", "0110001", "0101111", "0111011", "0110111", "0001011")
    private val R = L.map { p -> p.map { if (it == '0') '1' else '0' }.joinToString("") }
    private val G = R.map { it.reversed() }
    private val PARITY = listOf("LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG", "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL")

    private val C128 = (
        "212222 222122 222221 121223 121322 131222 122213 122312 132212 221213 221312 231212 112232 122132 122231 113222 123122 123221 223211 221132 " +
            "221231 213212 223112 312131 311222 321122 321221 312212 322112 322211 212123 212321 232121 111323 131123 131321 112313 132113 132311 211313 " +
            "231113 231311 112133 112331 132131 113123 113321 133121 313121 211331 231131 213113 213311 213131 311123 311321 331121 312113 312311 332111 " +
            "314111 221411 431111 111224 111422 121124 121421 141122 141221 112214 112412 122114 122411 142112 142211 241211 221114 413111 241112 134111 " +
            "111242 121142 121241 114212 124112 124211 411212 421112 421211 212141 214121 412121 111143 111341 131141 114113 114311 411113 411311 113141 " +
            "114131 311141 411131 211412 211214 211232 2331112"
        ).split(" ")
    private const val START_B = 104
    private const val START_C = 105
    private const val STOP = 106

    data class Encoded(val kind: String, val modules: String, val quietLeft: Int, val quietRight: Int)

    fun checkDigit(body: String): Int {
        var sum = 0
        for (i in body.indices) sum += (body[body.length - 1 - i] - '0') * (if (i % 2 == 0) 3 else 1)
        return (10 - sum % 10) % 10
    }

    private fun gtinOk(c: String) = checkDigit(c.dropLast(1)) == c.last() - '0'
    private fun digits(c: String, n: Int) = c.length == n && c.all { it in '0'..'9' }

    private fun ean13(c: String): String {
        val p = PARITY[c[0] - '0']
        val m = StringBuilder("101")
        for (i in 1..6) m.append((if (p[i - 1] == 'L') L else G)[c[i] - '0'])
        m.append("01010")
        for (i in 7..12) m.append(R[c[i] - '0'])
        return m.append("101").toString()
    }

    private fun ean8(c: String): String {
        val m = StringBuilder("101")
        for (i in 0..3) m.append(L[c[i] - '0'])
        m.append("01010")
        for (i in 4..7) m.append(R[c[i] - '0'])
        return m.append("101").toString()
    }

    private fun code128(text: String): String {
        val vals = mutableListOf<Int>()
        if (text.length >= 4 && text.length % 2 == 0 && text.all { it in '0'..'9' }) {
            vals += START_C
            for (i in text.indices step 2) vals += text.substring(i, i + 2).toInt()
        } else {
            vals += START_B
            for (ch in text) {
                val v = ch.code - 32
                require(v in 0..95) { "$ch can't go in a barcode" }
                vals += v
            }
        }
        vals += vals.withIndex().sumOf { (i, v) -> v * (if (i == 0) 1 else i) } % 103
        vals += STOP
        val m = StringBuilder()
        for (v in vals) C128[v].forEachIndexed { i, w -> repeat(w - '0') { m.append(if (i % 2 == 0) '1' else '0') } }
        return m.toString()
    }

    fun encode(code: String): Encoded = when {
        digits(code, 13) && gtinOk(code) -> Encoded("EAN-13", ean13(code), 11, 7)
        digits(code, 12) && gtinOk(code) -> Encoded("UPC-A", ean13("0$code"), 9, 9)
        digits(code, 8) && gtinOk(code) -> Encoded("EAN-8", ean8(code), 7, 7)
        else -> Encoded("Code 128", code128(code), 10, 10)
    }

    /** The bars as an SVG that stretches to its box */
    fun svg(code: String): String {
        val e = encode(code)
        val w = e.quietLeft + e.modules.length + e.quietRight
        val d = StringBuilder()
        var i = 0
        while (i < e.modules.length) {
            var j = i
            while (j < e.modules.length && e.modules[j] == e.modules[i]) j++
            if (e.modules[i] == '1') d.append("M${e.quietLeft + i},0h${j - i}v40h-${j - i}z")
            i = j
        }
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $w 40\" preserveAspectRatio=\"none\" shape-rendering=\"crispEdges\"><path d=\"$d\" fill=\"#000\"/></svg>"
    }
}

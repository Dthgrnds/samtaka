package slate.core

/** Frame rates in the order the recorder numbers them. A frame lasts [ms]; [nominal] is what the digits count to. */
enum class Rate(val label: String, val nominal: Int, val ms: Double, val drop: Boolean = false) {
    F23976("23.976", 24, 1001.0 / 24), F24("24", 24, 1000.0 / 24), F25("25", 25, 40.0),
    F2997("29.97 ND", 30, 1001.0 / 30), F2997D("29.97 DF", 30, 1001.0 / 30, true),
    F30("30 ND", 30, 1000.0 / 30), F30D("30 DF", 30, 1000.0 / 30, true);

    val perDay: Long get() = if (drop) 2_589_408L else 86_400L * nominal

    /** Frames since 00:00:00:00. Drop-frame skips two numbers each minute, except every tenth. */
    fun index(h: Int, m: Int, s: Int, f: Int): Long {
        val minutes = h * 60L + m
        val n = (minutes * 60 + s) * nominal + f
        return if (drop) n - 2 * (minutes - minutes / 10) else n
    }

    fun text(index: Long): String {
        var n = Math.floorMod(index, perDay)
        if (drop) {
            val tens = n / 17_982; val rest = n % 17_982
            n += 18 * tens + if (rest >= 2) 2 * ((rest - 2) / 1798) else 0
        }
        val s = n / nominal
        fun two(v: Long) = v.toString().padStart(2, '0')
        return "${two(s / 3600)}:${two(s / 60 % 60)}:${two(s % 60)}${if (drop) ";" else ":"}${two(n % nominal)}"
    }
}

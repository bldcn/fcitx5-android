/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

/**
 * Pure T9 (nine-grid) pinyin segmentation logic.
 *
 * The upstream fcitx5 pinyin engine only understands letter sequences, so the
 * nine-grid keyboard first turns a digit sequence (2=ABC ... 9=WXYZ) into a
 * ranked list of candidate pinyin combinations locally. Once the user picks
 * one combination, its letters are sent to the engine as ordinary key events
 * and the engine produces the real word candidates.
 */
object T9Pinyin {

    /** One candidate pinyin combination, e.g. parts = ["ni", "ge"]. */
    data class Combo(
        val parts: List<String>,
        /** True when the last part is an incomplete syllable prefix, e.g. "zh". */
        val partial: Boolean
    ) {
        /** Display form with syllable separator, e.g. "ni'ge". */
        val display: String get() = parts.joinToString("'")

        /** Letter sequence to send to the pinyin engine, separator included. */
        val engineInput: String get() = display
    }

    private val digitOf: Map<Char, Char> = buildMap {
        listOf("abc" to '2', "def" to '3', "ghi" to '4', "jkl" to '5',
            "mno" to '6', "pqrs" to '7', "tuv" to '8', "wxyz" to '9')
            .forEach { (letters, digit) -> letters.forEach { put(it, digit) } }
    }

    private fun codeOf(syllable: String): String =
        syllable.map { digitOf.getValue(it) }.joinToString("")

    /** digit code -> syllables with exactly that code */
    // lazy: SYLLABLES is declared below, object properties init in order.
    private val syllablesByCode: Map<String, List<String>> by lazy {
        SYLLABLES.groupBy(::codeOf)
    }

    /** digit code -> incomplete syllable prefixes (not complete syllables) */
    private val prefixesByCode: Map<String, List<String>> by lazy {
        val syllableSet = SYLLABLES.toHashSet()
        val prefixes = sortedSetOf<String>()
        for (s in SYLLABLES) {
            for (len in 1 until s.length) {
                val prefix = s.substring(0, len)
                if (prefix !in syllableSet) prefixes.add(prefix)
            }
        }
        prefixes.groupBy(::codeOf)
    }

    private val commonBoost: Map<String, Double> = run {
        val list = COMMON_SYLLABLES.split(' ').filter { it.isNotEmpty() }.distinct()
        list.mapIndexed { index, s -> s to 20.0 * (1.0 - index.toDouble() / list.size) }.toMap()
    }

    private val zeroInitial: Set<String> =
        ZERO_INITIAL_SYLLABLES.split(' ').filter { it.isNotEmpty() }.toHashSet()

    private fun syllableScore(s: String): Double =
        s.length * s.length * 4.0 + (commonBoost[s] ?: 0.0)

    /**
     * Ranked candidate combinations for [digits] (only '2'..'9' expected).
     * Exact segmentations rank above ones ending in an incomplete syllable;
     * among exact ones, fewer/longer syllables and common syllables win.
     * Returns an empty list when nothing matches (e.g. "4426").
     */
    fun combos(digits: String, limit: Int = 24): List<Combo> {
        if (digits.isEmpty()) return emptyList()
        val found = mutableListOf<Combo>()
        val parts = mutableListOf<String>()

        fun dfs(pos: Int) {
            // Longest syllables first, so the cap keeps the best candidates.
            if (found.size > 800) return
            if (pos == digits.length) {
                if (parts.isNotEmpty()) found.add(Combo(parts.toList(), partial = false))
                return
            }
            val maxLen = minOf(6, digits.length - pos)
            for (len in maxLen downTo 1) {
                val candidates = syllablesByCode[digits.substring(pos, pos + len)] ?: continue
                for (s in candidates) {
                    parts.add(s)
                    dfs(pos + len)
                    parts.removeAt(parts.lastIndex)
                }
            }
            // Allow the tail to be an incomplete syllable so users can pick a
            // combination before finishing a syllable, like iOS nine-grid.
            val tail = digits.substring(pos)
            if (tail.length <= 5) {
                prefixesByCode[tail]?.forEach { prefix ->
                    found.add(Combo(parts + prefix, partial = true))
                }
            }
        }
        dfs(0)

        return found
            .distinctBy { it.display }
            .map { combo ->
                var score = combo.parts.sumOf(::syllableScore) - combo.parts.size * 18.0
                // A zero-initial syllable in the middle (e.g. "ba'a") is unlikely.
                combo.parts.forEachIndexed { index, s ->
                    if (index > 0 && s in zeroInitial) score -= 12.0
                }
                if (combo.partial) score -= 18.0
                combo to score
            }
            .sortedWith(
                compareByDescending<Pair<Combo, Double>> { it.second }
                    .thenBy { it.first.parts.size }
                    .thenBy { it.first.display }
            )
            .take(limit)
            .map { it.first }
    }

    // Complete set of toneless Mandarin pinyin syllables (409 entries),
    // following the standard pinyin syllable chart. ü is written "v"
    // (nv, nve, lv, lve); after j/q/x/y it is written "u" as usual.
    private val SYLLABLES: List<String> = """
        a o e ai ei ao ou an en ang eng er
        yi ya ye yao you yan yin yang ying yong yu yue yuan yun yo
        wu wa wo wai wei wan wen wang weng
        ba bo bai bei bao ban ben bang beng bi bie biao bian bin bing bu
        pa po pai pei pao pou pan pen pang peng pi pie piao pian pin ping pu
        ma mo me mai mei mao mou man men mang meng mi mie miao miu mian min ming mu
        fa fo fei fou fan fen fang feng fu
        da de dai dei dao dou dan den dang deng dong di dia die diao diu dian ding
        du duo dui duan dun
        ta te tai tao tou tan tang teng tong ti tie tiao tian ting
        tu tuo tui tuan tun
        na ne nai nei nao nou nan nen nang neng nong ni nie niao niu nian nin niang ning
        nu nuo nuan nun nv nve
        la le lai lei lao lou lan lang leng long li lia lie liao liu lian lin liang ling
        lu luo luan lun lv lve lo
        ga ge gai gei gao gou gan gen gang geng gong gu gua guo guai gui guan gun guang
        ka ke kai kao kou kan ken kang keng kong ku kua kuo kuai kui kuan kun kuang
        ha he hai hei hao hou han hen hang heng hong hu hua huo huai hui huan hun huang
        ji jia jie jiao jiu jian jin jiang jing jiong ju jue juan jun
        qi qia qie qiao qiu qian qin qiang qing qiong qu que quan qun
        xi xia xie xiao xiu xian xin xiang xing xiong xu xue xuan xun
        zha zhe zhi zhai zhei zhao zhou zhan zhen zhang zheng zhong
        zhu zhua zhuo zhuai zhui zhuan zhun zhuang
        cha che chi chai chao chou chan chen chang cheng chong
        chu chua chuo chuai chui chuan chun chuang
        sha she shi shai shei shao shou shan shen shang sheng
        shu shua shuo shuai shui shuan shun shuang
        re ri rao rou ran ren rang reng rong ru ruo rui ruan run
        za ze zi zai zei zao zou zan zen zang zeng zong zu zuo zui zuan zun
        ca ce ci cai cao cou can cen cang ceng cong cu cuo cui cuan cun
        sa se si sai sao sou san sen sang seng song su suo sui suan sun
    """.trimIndent().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private const val ZERO_INITIAL_SYLLABLES =
        "a o e ai ei ao ou an en ang eng er " +
            "yi ya ye yao you yan yin yang ying yong yu yue yuan yun yo " +
            "wu wa wo wai wei wan wen wang weng"

    // High-frequency syllables, most common first; only used as a ranking
    // boost, so approximate ordering is fine.
    private const val COMMON_SYLLABLES =
        "de shi wo ni ta men zhe ge bu le zai you he ren zhong da wei shang guo dao shuo " +
            "yao qu jiu chu hui ke ye zi dui sheng neng er na xie suo duo tian yu hou zhi xia " +
            "kan fa mei lai hao ma ba a ne jin ming zuo wan zao xie qing wen zen yang shen " +
            "ke yi mei xiang ren wei jue xi huan ai peng lao xue xiao gong sheng huo jian di " +
            "fang dong nan bei qian zuo li wai kai jie shu ping jia liao lian jiao tong ning " +
            "ying xing jing ding ling bing cheng zheng geng deng feng meng leng teng beng " +
            "heng an en yin yun yuan yue wang liang jiang qiang niang xiang chang zhang " +
            "shang rang cang sang tang lang gang kang hang mang pang fang dang"
}

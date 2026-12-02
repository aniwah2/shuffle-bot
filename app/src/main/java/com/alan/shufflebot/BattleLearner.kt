package com.alan.shufflebot

/**
 * Aprende quais Pokémon são DESTA batalha (para o bot só jogar no tabuleiro certo).
 * Separado do serviço para poder ser testado com quadros de vídeo.
 */
class BattleLearner(private val reader: BoardReader, val knownThr: Float = 20f) {
    val known = ArrayList<FloatArray>()
    private var candidate: List<FloatArray>? = null
    private var streak = 0
    /** Último motivo de não ter aprendido (para diagnóstico). */
    var lastReason = ""
    /** Aparências que NÃO são Pokémon (caixote, bloco de metal, pedra...) vistas no começo da batalha. */
    val disrupt = ArrayList<FloatArray>()
    private var prevNames: Set<String>? = null
    private var dexStreak = 0

    fun isDisrupt(f: FloatArray) = !isKnown(f) && disrupt.any { reader.dist(it, f) < knownThr }

    /**
     * Com a Shuffle Dex: é batalha quando há pelo menos 2 espécies de Pokémon DE VERDADE (reconhecidas pela Dex)
     * com 3+ casas cada, iguais em 2 prints seguidos. Funciona mesmo com o tabuleiro cheio de disrupção.
     * Em menus e telas de captura cada Pokémon aparece no máximo em 1 casa, então não passa.
     */
    fun tryLearnDex(view: BoardView, feats: Array<FloatArray>): List<FloatArray> {
        val cnt = HashMap<Int, Int>()
        for (i in view.species.indices) if ((view.movable[i] || view.frozen[i]) && view.species[i] >= 0)
            cnt[view.species[i]] = (cnt[view.species[i]] ?: 0) + 1
        val looks = reader.speciesLook(view, feats)
        val poke = ArrayList<FloatArray>(); val other = ArrayList<FloatArray>()
        val cellsByName = HashMap<String, Int>()   // soma por NOME (nuvens/efeitos dividem a mesma espécie em grupos)
        for ((sp, look) in looks) {
            val c = cnt[sp] ?: 0
            val e = Dex.identify(look)
            if (e != null) { poke.add(look); cellsByName[e.baseName] = (cellsByName[e.baseName] ?: 0) + c }
            else if (c >= 3) other.add(look)
        }
        val strong = cellsByName.count { it.value >= 3 }
        val names = cellsByName.filter { it.value >= 2 }.keys
        // menus/captura: cada Pokémon aparece no máximo em 1 casa → nunca passa
        if ((strong < 2 && names.size < 3) || view.empty > 6) {
            lastReason = "Pokémon reconhecidos: ${names.size} (${names.joinToString()})"
            prevNames = null; dexStreak = 0; return emptyList()
        }
        // confirma se pelo menos 2 dos mesmos Pokémon aparecem no print anterior (nuvens/efeitos mudam o resto)
        val pn = prevNames
        dexStreak = if (pn != null && names.count { it in pn } >= 2) dexStreak + 1 else 0
        prevNames = names
        lastReason = "vi ${names.joinToString()} (confirmando)"
        if (dexStreak < 1) return emptyList()
        known.addAll(poke); disrupt.addAll(other)
        return poke
    }

    /**
     * Distância "aparada": compara bloco a bloco (8×8 blocos) e ignora os 30% de blocos mais diferentes.
     * Efeitos que cobrem PARTE da casa (faixas de luz, números de dano, brilho do Mega) não estragam a leitura.
     */
    fun trimmedDist(a: FloatArray, b: FloatArray): Float {
        val nb = minOf(a.size, b.size) / 3
        if (nb == 0) return Float.MAX_VALUE
        val d = FloatArray(nb)
        for (k in 0 until nb) { val o = k * 3
            d[k] = kotlin.math.abs(a[o] - b[o]) + kotlin.math.abs(a[o + 1] - b[o + 1]) + kotlin.math.abs(a[o + 2] - b[o + 2]) }
        d.sort()
        val keep = (nb * 7) / 10
        var s = 0f
        for (k in 0 until keep) s += d[k]
        return s / (keep * 3)
    }

    /**
     * Qual Pokémon do time está nesta casa? [groups] = para cada aparência conhecida, o número do grupo
     * (aparências do mesmo Pokémon têm o mesmo grupo). Só responde se o melhor for claramente melhor que
     * o segundo de OUTRO grupo; na dúvida devolve -1 (a casa fica de fora em vez de virar jogada errada).
     */
    fun classify(f: FloatArray, groups: IntArray, thr: Float = knownThr, margin: Float = 5f): Int {
        var b1 = Float.MAX_VALUE; var g1 = -1; var b2 = Float.MAX_VALUE
        for (k in known.indices) {
            val d = trimmedDist(known[k], f)
            val gk = groups.getOrElse(k) { k }
            if (d < b1) { if (gk != g1) b2 = b1; b1 = d; g1 = gk }
            else if (gk != g1 && d < b2) b2 = d
        }
        return if (g1 >= 0 && b1 < thr && b2 - b1 > margin) g1 else -1
    }

    /**
     * Troca a espécie de cada casa pelo Pokémon do time (1000 + grupo). Casas CONGELADAS/com barreira não
     * batem direto com o ícone (ficam esbranquiçadas): herdam o Pokémon das casas livres do mesmo grupo
     * que a leitura do tabuleiro já tinha juntado. Sem isso, combinações que usam peça congelada somem.
     */
    fun relabel(view: BoardView, feats: Array<FloatArray>, groups: IntArray, thr: Float = knownThr, margin: Float = 5f) {
        val n = view.species.size
        val cls = IntArray(n) { if (view.isEmpty[it] || view.species[it] < 0) -1 else classify(feats[it], groups, thr, margin) }
        val votes = HashMap<Int, HashMap<Int, Int>>()
        for (i in 0 until n) if (cls[i] >= 0 && !view.frozen[i]) {
            val m = votes.getOrPut(view.species[i]) { HashMap() }; m[cls[i]] = (m[cls[i]] ?: 0) + 1
        }
        val old = view.species.copyOf()
        for (i in 0 until n) {
            if (cls[i] >= 0) { view.species[i] = 1000 + cls[i]; continue }
            if (!view.frozen[i] || old[i] < 0) continue
            val m = votes[old[i]] ?: continue
            val best = m.maxByOrNull { it.value } ?: continue
            if (best.value * 3 >= m.values.sum() * 2) view.species[i] = 1000 + best.key
        }
    }

    fun isKnown(f: FloatArray) = known.any { reader.dist(it, f) < knownThr }

    /** Aparência média das espécies (livres) que têm pelo menos [minCells] casas (livres + congeladas). */
    fun freeLooks(view: BoardView, feats: Array<FloatArray>, minCells: Int): List<FloatArray> {
        val cnt = HashMap<Int, Int>()
        for (i in view.species.indices) if ((view.movable[i] || view.frozen[i]) && view.species[i] >= 0)
            cnt[view.species[i]] = (cnt[view.species[i]] ?: 0) + 1
        val looks = reader.speciesLook(view, feats)
        return cnt.filter { it.value >= minCells }.keys.mapNotNull { looks[it] }
    }

    /** Tenta aprender com este quadro. Retorna as aparências aprendidas agora (vazio se ainda não). */
    fun tryLearn(view: BoardView, feats: Array<FloatArray>): List<FloatArray> {
        val problem = reader.boardProblem(view)
        val looks = when {
            problem != null -> { lastReason = "problema: $problem"; emptyList() }
            view.empty > 2 -> { lastReason = "vazias: ${view.empty}"; emptyList() }
            else -> freeLooks(view, feats, 4).also { if (it.size < 3) lastReason = "só ${it.size} espécies com 4+ casas" }
        }
        if (looks.size < 3) { candidate = null; streak = 0; return emptyList() }
        val prevC = candidate
        val same = prevC != null && prevC.size == looks.size && looks.all { l -> prevC.any { reader.dist(it, l) < knownThr } }
        streak = if (same) streak + 1 else 0
        candidate = looks
        lastReason = "estável há $streak quadro(s)"
        if (streak >= 2) { known.addAll(looks); return looks }
        return emptyList()
    }
}

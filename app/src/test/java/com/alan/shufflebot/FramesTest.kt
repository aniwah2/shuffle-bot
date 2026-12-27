package com.alan.shufflebot

import org.junit.Test
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Roda a leitura do tabuleiro (o mesmo código do app) em quadros de vídeos reais
 * e imprime o que o bot "entende" de cada um. Saída aparece no log do GitHub Actions.
 */
class FramesTest {
    /** Leitor mínimo de PNG (RGB/RGBA 8 bits, sem entrelaçamento). */
    private fun load(name: String): ArrayImg {
        val bytes = File(javaClass.classLoader!!.getResource("frames/$name")!!.toURI()).readBytes()
        var p = 8
        var w = 0; var h = 0; var ct = 0
        val idat = ByteArrayOutputStream()
        fun int(o: Int) = ((bytes[o].toInt() and 255) shl 24) or ((bytes[o + 1].toInt() and 255) shl 16) or
            ((bytes[o + 2].toInt() and 255) shl 8) or (bytes[o + 3].toInt() and 255)
        while (p < bytes.size) {
            val len = int(p); val type = String(bytes, p + 4, 4)
            if (type == "IHDR") { w = int(p + 8); h = int(p + 12); ct = bytes[p + 17].toInt() }
            if (type == "IDAT") idat.write(bytes, p + 8, len)
            if (type == "IEND") break
            p += 12 + len
        }
        val bpp = if (ct == 6) 4 else 3
        val inf = Inflater(); inf.setInput(idat.toByteArray())
        val stride = w * bpp
        val raw = ByteArray((stride + 1) * h)
        var off = 0
        while (off < raw.size) { val n = inf.inflate(raw, off, raw.size - off); if (n == 0 && (inf.finished() || inf.needsInput())) break; off += n }
        val cur = IntArray(stride); val prev = IntArray(stride)
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val f = raw[y * (stride + 1)].toInt()
            val base = y * (stride + 1) + 1
            for (x in 0 until stride) {
                val v = raw[base + x].toInt() and 255
                val a = if (x >= bpp) cur[x - bpp] else 0
                val b = prev[x]
                val c = if (x >= bpp) prev[x - bpp] else 0
                cur[x] = when (f) {
                    1 -> v + a; 2 -> v + b; 3 -> v + (a + b) / 2
                    4 -> { val pp = a + b - c; val pa = Math.abs(pp - a); val pb = Math.abs(pp - b); val pc = Math.abs(pp - c)
                           v + (if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c) }
                    else -> v
                } and 255
            }
            for (x in 0 until w) px[y * w + x] = (0xFF shl 24) or (cur[x * bpp] shl 16) or (cur[x * bpp + 1] shl 8) or cur[x * bpp + 2]
            System.arraycopy(cur, 0, prev, 0, stride)
        }
        return ArrayImg(w, h, px)
    }

    private fun describe(tag: String, img: ArrayImg, g: BoardGeom, learner: BattleLearner?) {
        val r = BoardReader()
        val feats = r.features(img, g)
        if (feats == null) { println("[$tag] grade fora da imagem"); return }
        val border = r.frozenByBorder(img, g)
        val v = r.analyze(feats, 15f, border)
        val sb = StringBuilder()
        for (row in 0 until 6) {
            sb.append("    ")
            for (c in 0 until 6) {
                val i = row * 6 + c
                val s = v.species[i]
                sb.append(when { v.isEmpty[i] -> "  _"; s < 0 -> "  B"; v.frozen[i] -> String.format("%2d*", s); else -> String.format("%3d", s) })
            }
            sb.append('\n')
        }
        val learned = learner?.tryLearn(v, feats)
        println("[$tag] tipos=${v.types} blocos=${v.blocks} vazias=${v.empty} gelo=${v.frozen.count { it }} " +
            "problema=${r.boardProblem(v)} borda=${border.count { it }} " +
            (if (learner != null) "aprendeu=${learned!!.size} motivo='${learner.lastReason}'" else ""))
        print(sb)
    }

    @Test fun video5_tabuleiroParado() {
        val g = BoardGeom(14, 1208, 1052)
        val learner = BattleLearner(BoardReader())
        for (t in listOf("020", "021", "022", "040")) describe("v5_$t", load("v5_$t.png"), g, learner)
        println("v5 aprendidos: ${learner.known.size}")
    }

    private fun dexLearn(name: String, times: Int = 2): String {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val img = load(name)
        val r = BoardReader()
        val g = BoardGeom.guess(img.width, img.height)
        val l = BattleLearner(r)
        var learned = 0
        repeat(times) {
            val f = r.features(img, g) ?: return "fora"
            val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            learned += l.tryLearnDex(v, f).size
        }
        return if (learned > 0) "BATALHA (${l.known.size} Pokémon, ${l.disrupt.size} disrupções) — ${l.lastReason}" else "não — ${l.lastReason}"
    }

    @Test fun dex_reconheceBatalhaDificilENaoMenus() {
        println("== batalhas (devem ser reconhecidas)")
        for (n in listOf("v71_011", "v71_012", "v72_006", "v72_007", "v73_006", "v73_007", "v73_010", "v6_003", "v5_020", "ex4", "blocos", "v4_060", "v12_005", "v12_041", "v12_061", "v12_081", "v12_121"))
            println("[batalha] $n: ${dexLearn("$n.png")}")
        println("== fora de batalha (NUNCA podem ser reconhecidas)")
        for (n in listOf("v71_003", "v71_005", "v72_045", "v72_050", "v2_100", "v2_110", "v2_122", "v4_030"))
            println("[fora] $n: ${dexLearn("$n.png", 3)}")
    }

    @Test fun tempoPorQuadro() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader()
        val img = load("v10_s4.png"); val g = BoardGeom.guess(img.width, img.height)
        fun once(): Long {
            val t0 = System.nanoTime()
            val f = r.features(img, g)!!
            val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            val names = r.speciesLook(v, f).mapValues { Dex.identify(it.value) }
            val sp = IntArray(36) { v.species[it] }
            Solver.best(sp, 6, emptySet(), BooleanArray(36) { !v.movable[it] }, v.frozen)
            return (System.nanoTime() - t0) / 1_000_000
        }
        repeat(5) { once() }
        val ts = (1..20).map { once() }.sorted()
        println("[tempo] por quadro (computador do GitHub): mediana ${ts[10]} ms, pior ${ts.last()} ms")
    }

    @Test fun xerneas_semJogada() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader(); val l = BattleLearner(r)
        for (n in listOf("v10_a", "v10_b", "v10_c", "v10_a")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v0 = r.analyze(f, 15f, r.frozenByBorder(img, g))
            if (l.known.isEmpty()) { if (l.tryLearnDex(v0, f).isEmpty() && l.known.isEmpty()) l.tryLearn(v0, f) }
        }
        val team = l.known.mapNotNull { Dex.identify(it)?.baseName }.toHashSet()
        println("[xer] aprendeu ${l.known.size}: $team — ${l.lastReason}")
        for (n in listOf("v10_s1", "v10_s2", "v10_s3", "v10_s4")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            val spName = HashMap<Int, String>()
            for ((sp, look) in r.speciesLook(v, f)) Dex.identify(look)?.let { spName[sp] = it.baseName }
            val knownFree = BooleanArray(36) { v.movable[it] && (l.isKnown(f[it]) || spName[v.species[it]]?.let { x -> x in team } == true) }
            val canon = HashMap<Int, Int>(); val first = HashMap<String, Int>()
            for ((sp, nm) in spName) canon[sp] = first.getOrPut(nm) { sp }
            val sb = StringBuilder()
            for (row in 0 until 6) { sb.append("      "); for (c in 0 until 6) { val i = row * 6 + c
                val s = v.species[i]; val cs = canon[s] ?: s
                sb.append(when { s < 0 -> "  B"; v.frozen[i] -> String.format("%2d*", cs); knownFree[i] -> String.format("%3d", cs); else -> String.format("%2d?", cs) }) }; sb.append('\n') }
            val spK = IntArray(36) { if (knownFree[it]) (canon[v.species[it]] ?: v.species[it]) else -(it + 1) }
            val mvK = Solver.best(spK, 6, emptySet(), BooleanArray(36) { !knownFree[it] })
            val spA = IntArray(36) { val s = v.species[it]; if (s >= 0) (canon[s] ?: s) else s }
            val mvA = Solver.best(spA, 6, emptySet(), BooleanArray(36) { !v.movable[it] }, v.frozen)
            println("[xer] $n: nomes=${spName.values.toSet()}  (? = Pokémon que o bot NÃO aceitou mexer)\n$sb" +
                "[xer]   jogada só com reconhecidos: $mvK | com todos os livres: $mvA")
        }
    }

    @Test fun roserade_semJogada() {
        val adopted = HashSet<String>()
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader(); val l = BattleLearner(r)
        for (n in listOf("v13_023", "v13_025", "v13_023")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v0 = r.analyze(f, 15f, r.frozenByBorder(img, g))
            if (l.known.isEmpty()) { if (l.tryLearnDex(v0, f).isEmpty() && l.known.isEmpty()) l.tryLearn(v0, f) }
        }
        val team = l.known.mapNotNull { Dex.identify(it)?.baseName }.toHashSet()
        // mesma regra do bot: nome da Dex com 2+ casas em 2 prints seguidos entra no time
        for (n in listOf("v13_041", "v13_041")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            val cnt = HashMap<Int, Int>()
            for (i in 0 until 36) if ((v.movable[i] || v.frozen[i]) && v.species[i] >= 0) cnt[v.species[i]] = (cnt[v.species[i]] ?: 0) + 1
            for ((sp, look) in r.speciesLook(v, f)) { val e = Dex.identify(look) ?: continue
                if (e.baseName !in team && (cnt[sp] ?: 0) >= 2 && !l.isDisrupt(look)) { if (n == "v13_041" && adopted.add(e.baseName) ) Unit else team.add(e.baseName) } }
        }
        team.addAll(adopted)
        println("[rose] aprendeu ${l.known.size}: $team — ${l.lastReason}")
        for (n in listOf("v13_041", "v13_055", "v13_069", "v13_079")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            val spName = HashMap<Int, String>()
            for ((sp, look) in r.speciesLook(v, f)) Dex.identify(look)?.let { spName[sp] = it.baseName }
            val knownFree = BooleanArray(36) { v.movable[it] && (l.isKnown(f[it]) || spName[v.species[it]]?.let { x -> x in team } == true) }
            val canon = HashMap<Int, Int>(); val first = HashMap<String, Int>()
            for ((sp, nm) in spName) canon[sp] = first.getOrPut(nm) { sp }
            val sb = StringBuilder()
            for (row in 0 until 6) { sb.append("      "); for (c in 0 until 6) { val i = row * 6 + c
                val s = v.species[i]; val cs = canon[s] ?: s
                sb.append(when { s < 0 -> "  B"; v.frozen[i] -> String.format("%2d*", cs); knownFree[i] -> String.format("%3d", cs); else -> String.format("%2d?", cs) }) }; sb.append('\n') }
            val spK = IntArray(36) { if (knownFree[it]) (canon[v.species[it]] ?: v.species[it]) else -(it + 1) }
            val mvK = Solver.best(spK, 6, emptySet(), BooleanArray(36) { !knownFree[it] })
            val spA = IntArray(36) { val s = v.species[it]; if (s >= 0) (canon[s] ?: s) else s }
            val mvA = Solver.best(spA, 6, emptySet(), BooleanArray(36) { !v.movable[it] }, v.frozen)
            println("[rose] $n: team=$team porEspecie=" + r.speciesLook(v, f).map { (sp, lk) -> val e = Dex.identify(lk); "$sp=${e?.name}" + (if (l.isDisrupt(lk)) "(disr)" else "") + "/" + Dex.disruptionKind(lk) })
            println("[rose] $n: nomes=${spName.values.toSet()}  (? = Pokémon que o bot NÃO aceitou mexer)\n$sb" +
                "[rose]   jogada só com reconhecidos: $mvK | com todos os livres: $mvA")
        }
    }

    private fun nuvemDiag(tag: String, learn: List<String>, boards: List<String>) {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader(); val l = BattleLearner(r)
        for (n in learn) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v0 = r.analyze(f, 15f, r.frozenByBorder(img, g))
            if (l.known.isEmpty()) { if (l.tryLearnDex(v0, f).isEmpty() && l.known.isEmpty()) l.tryLearn(v0, f) }
        }
        val team = l.known.mapNotNull { Dex.identify(it)?.baseName }.toHashSet()
        println("[$tag] time: $team — ${l.lastReason}")
        for (n in boards) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            val spName = HashMap<Int, String>()
            for ((sp, look) in r.speciesLook(v, f)) Dex.identify(look)?.let { spName[sp] = it.baseName }
            val knownFree = BooleanArray(36) { v.movable[it] && (l.isKnown(f[it]) || spName[v.species[it]]?.let { x -> x in team } == true) }
            val canon = HashMap<Int, Int>(); val first = HashMap<String, Int>()
            for ((sp, nm) in spName) canon[sp] = first.getOrPut(nm) { sp }
            val dk = IntArray(36) { if (knownFree[it]) 0 else when (Dex.disruptionKind(f[it])) { "rocha" -> 1; "bloco" -> 2; "nuvem" -> 3; "metal" -> 4; else -> 0 } }
            val sb = StringBuilder()
            for (row in 0 until 6) { sb.append("      "); for (c in 0 until 6) { val i = row * 6 + c
                sb.append(when { knownFree[i] -> String.format("%3d", canon[v.species[i]] ?: v.species[i]); dk[i] == 3 -> "  N"; dk[i] == 4 -> "  M"; dk[i] == 1 -> "  R"; dk[i] == 2 -> "  X"; v.frozen[i] -> "  *"; else -> "  ?" }) }; sb.append('\n') }
            println("[$tag] $n nomes=${spName.toSortedMap()}\n$sb")
            for (i in 0 until 36) if (!knownFree[i] && dk[i] == 0)
                println("[$tag]    ? (${i / 6},${i % 6}) sp=${v.species[i]} ${spName[v.species[i]]} movable=${v.movable[i]} dist=${Dex.disruptionDists(f[i]).mapValues { it.value.toInt() }}")
            val sp = IntArray(36) { if (knownFree[it]) (canon[v.species[it]] ?: v.species[it]) else -(it + 1) }
            val mv = Solver.best(sp, 6, emptySet(), BooleanArray(36) { !knownFree[it] }, dkind = dk, explore = BooleanArray(36) { dk[it] == 3 })
            println("[$tag]   jogada: $mv ${mv?.let { "(${it.from / 6},${it.from % 6})->(${it.to / 6},${it.to % 6})" }}")
        }
    }

    @Test fun nuvemPelaCor_semFalsoPositivo() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader()
        for (fl in File("src/test/resources/frames").listFiles()!!.sortedBy { it.name }) {
            val img = load(fl.name); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g) ?: continue
            val nuv = (0 until 36).filter { Dex.looksLikeCloud(f[it]) }
            val ids = (0 until 36).filter { Dex.identify(f[it]) != null && Dex.looksLikeCloud(f[it]) }
            println("[cor] ${fl.name}: nuvens=${nuv.size}" + (if (ids.isNotEmpty()) " !!! Pokémon marcado como nuvem: $ids" else ""))
        }
    }

    @Test fun congelados_latios41() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader(); val l = BattleLearner(r)
        for (n in listOf("v27_050", "v27_060", "v27_050")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            if (l.known.isEmpty()) l.tryLearnDex(v, f)
        }
        val ents = l.known.map { Dex.identify(it) }
        val groups = IntArray(l.known.size) { k -> val n = ents[k]?.baseName; if (n == null) k else (0..k).first { ents[it]?.baseName == n } }
        val img = load("v27_060.png"); val g = BoardGeom.guess(img.width, img.height)
        val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
        l.relabel(v, f, groups)
        val kf = BooleanArray(36) { v.movable[it] && v.species[it] in 1000 until 2000 }
        val ks = (0 until 36).filter { kf[it] }.map { v.species[it] }.toHashSet()
        val sp = IntArray(36) { if (kf[it] || (v.frozen[it] && v.species[it] in ks)) v.species[it] else -(it + 1) }
        val sb = StringBuilder()
        for (row in 0 until 6) { sb.append("      "); for (c in 0 until 6) { val i = row * 6 + c
            sb.append(if (sp[i] >= 1000) "  " + (ents[sp[i] - 1000]?.name?.take(2) ?: "#") + (if (v.frozen[i]) "*" else " ") else "  . ") }; sb.append('\n') }
        val m = Solver.best(sp, 6, emptySet(), BooleanArray(36) { !kf[it] }, v.frozen)
        println("[cong] time=${ents.map { it?.name }} congeladas=${v.frozen.count { it }}\n$sb[cong] jogada: $m")
        org.junit.Assert.assertNotNull("tem jogada usando peça congelada", m)
    }

    @Test fun classificacao_latios() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader(); val l = BattleLearner(r)
        for (n in listOf("v26_110", "v26_114", "v26_118", "v26_122", "v26_126", "v26_130")) {
            if (l.known.isNotEmpty()) break
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            l.tryLearnDex(v, f); println("[lat] aprender $n: ${l.lastReason}")
        }
        val ents = l.known.map { Dex.identify(it) }
        println("[lat] time: ${ents.map { it?.name }}")
        val groups = IntArray(l.known.size) { k -> val n = ents[k]?.baseName; if (n == null) k else (0..k).first { ents[it]?.baseName == n } }
        for (n in listOf("v26_200", "v26_210", "v26_220", "v26_240", "v26_260")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            val sb = StringBuilder()
            var nOld = 0; var nNew = 0
            for (row in 0 until 6) { sb.append("      ")
                for (c in 0 until 6) { val i = row * 6 + c
                    val k = if (v.isEmpty[i] || v.species[i] < 0) -2 else l.classify(f[i], groups)
                    val old = v.movable[i] && l.isKnown(f[i])
                    if (old) nOld++; if (k >= 0) nNew++
                    sb.append(when (k) { -2 -> "  ."; -1 -> "  ?"; else -> "  " + (ents[k]?.name?.take(2) ?: "#$k") }) }
                sb.append('\n') }
            println("[lat] $n: antes=$nOld agora=$nNew\n$sb")
        }
    }

    @Test fun casasVazias_fase188() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader(); val l = BattleLearner(r)
        for (n in listOf("v24_030", "v24_032", "v24_030", "v24_120", "v24_150")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            if (l.known.isEmpty()) l.tryLearnDex(v, f)
            val kf = BooleanArray(36) { v.movable[it] && l.isKnown(f[it]) }
            val rec = (0 until 36).count { v.species[it] >= 0 && (kf[it] || v.frozen[it]) }
            val sp = IntArray(36) { if (kf[it]) v.species[it] else -(it + 1) }
            val m = Solver.best(sp, 6, emptySet(), BooleanArray(36) { !kf[it] }, v.frozen, empty = v.isEmpty)
            println("[vazias] $n: vazias=${v.empty} reconhecidas=$rec livres=${kf.count { it }} time=${l.known.mapNotNull { Dex.identify(it)?.name }} jogada=$m")
        }
    }

    @Test fun jogadas_modeloDeDano() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val a = Dex.findByText("Zapdos")!!; val b = Dex.findByText("Vaporeon")!!; val c = Dex.findByText("Pikachu")!!; val d = Dex.findByText("Raichu")!!
        val opp = Dex.findByText("Blastoise")!!
        val v = SpeciesValue.from(arrayOf(a, b, c, d), opp, emptyMap(), true)
        println("[jog] dano por combinação: Zapdos=${v.dmg[0]} Vaporeon=${v.dmg[1]} Pikachu=${v.dmg[2]} Raichu=${v.dmg[3]}  skill Zapdos=${v.skill[0].toList()}")
        // 0=Zapdos(×2) 1=Vaporeon(×½) 2=Pikachu 3=Raichu.  Opções: trinca de Vaporeon em cima, 4 de Zapdos no meio.
        val lab = intArrayOf(
            1, 1, 2, 1, 3, 2,
            2, 3, 1, 3, 2, 3,
            0, 0, 3, 0, 0, 2,
            3, 2, 0, 2, 3, 1,
            2, 3, 1, 3, 2, 3,
            3, 2, 3, 1, 3, 2)
        val t0 = System.nanoTime()
        val m = Solver.bestPlanned(lab, 6, emptySet(), BooleanArray(36), null, null, null, v, null, null, null)
        val simple = Solver.best(lab, 6, emptySet(), BooleanArray(36), value = v)
        println("[jog] planejada: $m (${(System.nanoTime() - t0) / 1000} µs) | antiga: $simple")
        org.junit.Assert.assertNotNull(m)
        org.junit.Assert.assertTrue("deve fechar os 4+ Zapdos (linha 2)", m!!.cells.all { it / 6 == 2 } && m.cells.size >= 4)
    }

    @Test fun dano_preferePokemonSuperEfetivo() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val vap = Dex.findByText("Vaporeon")!!; val amp = Dex.findByText("Mega Ampharos")!!
        val zap = Dex.findByText("Zapdos")!!; val opp = Dex.findByText("Blastoise")!!
        val v = SpeciesValue.from(arrayOf(vap, amp, zap), opp, emptyMap(), true)
        println("[dano] pesos Vaporeon=${v.weight[0]} MegaAmpharos=${v.weight[1]} Zapdos=${v.weight[2]}")
        // linha 0: Vaporeon pode fazer 4 (com cascata); linha 5: Mega Ampharos só 3
        val lab = intArrayOf(
            0, 0, 2, 0, 2, 2,
            2, 1, 0, 2, 1, 0,
            1, 2, 1, 0, 2, 1,
            2, 0, 2, 1, 0, 2,
            0, 2, 0, 2, 1, 0,
            1, 1, 2, 1, 0, 2)
        val m = Solver.best(lab, 6, emptySet(), BooleanArray(36), value = v)
        println("[dano] escolhida: $m espécie=${m?.cells?.firstOrNull()?.let { lab[it] }}")
    }

    @Test fun recomendacao() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        for (n in listOf("Nidoking", "Rowlet", "Volcanion", "Blaziken", "Xerneas")) {
            val opp = Dex.findByText(n) ?: continue
            val team = listOfNotNull(Dex.findByText("Charizard"), Dex.findByText("Pikachu"), Dex.findByText("Swampert"))
            val rc = Dex.recommend(opp, team); println("[rec] " + rc.text().replace("\n", " | ") + " | idx=" + rc.picks.map { it.index })
        }
    }

    @Test fun planejador_duasJogadas() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader(); val l = BattleLearner(r)
        for (n in listOf("v13_023", "v13_025", "v13_023")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v0 = r.analyze(f, 15f, r.frozenByBorder(img, g))
            if (l.known.isEmpty()) l.tryLearnDex(v0, f)
        }
        for (n in listOf("v13_041", "v13_055", "v13_069")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
            val knownFree = BooleanArray(36) { v.movable[it] && l.isKnown(f[it]) }
            val sp = IntArray(36) { if (knownFree[it]) v.species[it] else -(it + 1) }
            val bl = BooleanArray(36) { !knownFree[it] }
            val t0 = System.nanoTime()
            val m1 = Solver.best(sp, 6, emptySet(), bl, v.frozen)
            val t1 = System.nanoTime()
            val m2 = Solver.bestPlanned(sp, 6, emptySet(), bl, v.frozen, null, null, null, null, null, null)
            val t2 = System.nanoTime()
            println("[plano] $n: simples=$m1 (${(t1 - t0) / 1000} µs) | planejado=$m2 (${(t2 - t1) / 1000} µs)")
        }
    }

    @Test fun nuvem_apostaNoQueEstaEmbaixo() {
        // tabuleiro sem nenhuma jogada visível; nuvem em (2,2) (casa 14). Se embaixo for o 0, soltar/trocar combina.
        val lab = intArrayOf(
            0, 1, 2, 3, 0, 1,
            2, 3, 0, 1, 2, 3,
            0, 1, -15, 3, 0, 1,
            2, 3, 0, 1, 2, 3,
            1, 0, 3, 2, 1, 0,
            3, 2, 1, 0, 3, 2)
        val blocked = BooleanArray(36) { it == 14 }
        val dk = IntArray(36) { if (it == 14) 3 else 0 }
        val ex = BooleanArray(36) { it == 14 }
        println("[aposta] sem palpite: ${Solver.best(lab, 6, emptySet(), blocked, dkind = dk, explore = ex)}")
        val t0 = System.nanoTime()
        var found = 0
        repeat(50) {
            for (c in 0..3) {
                val l2 = lab.copyOf(); l2[14] = c
                val b2 = blocked.copyOf(); b2[14] = false
                val m = Solver.best(l2, 6, emptySet(), b2, dkind = dk, explore = ex, guessed = BooleanArray(36) { it == 14 })
                if (m != null && it == 0) { println("[aposta] se embaixo for $c: $m"); found++ }
            }
        }
        println("[aposta] achou jogada para $found de 4 palpites; 200 buscas em ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    @Test fun nuvemNegra_blaziken() {
        nuvemDiag("blz", listOf("v14a_017", "v14a_019", "v14a_017"), listOf("v14a_063", "v14a_067", "v14a_071"))
        nuvemDiag("blz2", listOf("v14b_006", "v14b_007", "v14b_006"), listOf("v14b_011", "v14b_014", "v14b_020"))
    }

    @Test fun nuvens_soMexeEmPokemonReconhecido() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val r = BoardReader()
        val l = BattleLearner(r)
        for (n in listOf("v8_a", "v8_b", "v8_c", "v8_a", "v8_b")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val f = r.features(img, g)!!; val v0 = r.analyze(f, 15f, r.frozenByBorder(img, g))
            if (l.known.isEmpty()) { if (l.tryLearnDex(v0, f).isEmpty() && l.known.isEmpty()) l.tryLearn(v0, f) }
            println("[nuvem] $n -> ${l.lastReason} (aprendidos ${l.known.size})")
            val cnt = HashMap<Int, Int>(); val mov = HashMap<Int, Int>()
            for (i in 0 until 36) if (v0.species[i] >= 0) { cnt[v0.species[i]] = (cnt[v0.species[i]] ?: 0) + 1; if (v0.movable[i]) mov[v0.species[i]] = (mov[v0.species[i]] ?: 0) + 1 }
            val looks = r.speciesLook(v0, f)
            println("[nuvem]    espécies: " + cnt.entries.sortedBy { -it.value }.joinToString { (sp, c) -> "$sp: $c casas (${mov[sp] ?: 0} livres) = ${looks[sp]?.let { Dex.identify(it)?.name } ?: "?"}" } +
                " | gelo=${v0.frozen.count { it }} blocos=${v0.blocks} vazias=${v0.empty}")
        }
        println("[nuvem] aprendeu ${l.known.size} Pokémon / ${l.disrupt.size} disrupções: ${l.lastReason}")
        val img = load("v8_nuvem.png"); val g = BoardGeom.guess(img.width, img.height)
        val f = r.features(img, g)!!; val v = r.analyze(f, 15f, r.frozenByBorder(img, g))
        val spName = HashMap<Int, String>()
        for ((sp, look) in r.speciesLook(v, f)) Dex.identify(look)?.let { spName[sp] = it.baseName }
        val teamNames = l.known.mapNotNull { Dex.identify(it)?.baseName }.toHashSet()
        println("[nuvem] time: $teamNames")
        val knownFree = BooleanArray(36) { v.movable[it] && (l.isKnown(f[it]) || spName[v.species[it]]?.let { n -> n in teamNames } == true) }
        val canon = HashMap<Int, Int>(); val first = HashMap<String, Int>()
        for ((sp, n) in spName) canon[sp] = first.getOrPut(n) { sp }
        val sb = StringBuilder()
        for (row in 0 until 6) { sb.append("    "); for (c in 0 until 6) { val i = row * 6 + c
            sb.append(if (knownFree[i]) String.format("%3d", canon[v.species[i]] ?: v.species[i]) else "  .") }; sb.append('\n') }
        print("[nuvem] casas que o bot pode mexer (. = nuvem/caixote/desconhecido):\n$sb")
        val sp = IntArray(36) { if (knownFree[it]) (canon[v.species[it]] ?: v.species[it]) else -(it + 1) }
        val mv = Solver.best(sp, 6, emptySet(), BooleanArray(36) { !knownFree[it] })
        println("[nuvem] jogada escolhida (só visíveis): $mv")
        val dk = IntArray(36) { if (knownFree[it]) 0 else when (Dex.disruptionKind(f[it])) { "rocha" -> 1; "bloco" -> 2; "nuvem" -> 3; "metal" -> 4; else -> 0 } }
        println("[nuvem] disrupções: " + (0 until 36).groupingBy { dk[it] }.eachCount().filterKeys { it > 0 }.mapKeys { listOf("", "rocha", "bloco", "nuvem", "metal")[it.key] })
        val mv2 = Solver.best(sp, 6, emptySet(), BooleanArray(36) { !knownFree[it] }, dkind = dk, explore = BooleanArray(36) { dk[it] == 3 })
        println("[nuvem] jogada com rochas/nuvens: $mv2 (de ${mv2?.from?.let { "(${it / 6},${it % 6})" }} para ${mv2?.to?.let { "(${it / 6},${it % 6})" }})")
    }

    @Test fun dex_caixoteNaoEPokemon() {
        val dexJson = File("src/main/assets/dex.json").readText()
        val spr = File("src/main/assets/sprites.bin").readBytes()
        Dex.loadFrom(dexJson, spr)
        val img = load("v6_003.png")
        val r = BoardReader()
        val g = BoardGeom.guess(img.width, img.height)
        val feats = r.features(img, g)!!
        val v = r.analyze(feats, 15f, r.frozenByBorder(img, g))
        val counts = v.species.filter { it >= 0 }.groupingBy { it }.eachCount()
        for ((sp, look) in r.speciesLook(v, feats)) println("[dex] espécie $sp (${counts[sp]} casas) -> ${Dex.identify(look)?.name ?: "NÃO É POKÉMON (${Dex.disruptionKind(look) ?: "?"})"}")
    }

    @Test fun semCalibracao_estimaEAjusta() {
        val r = BoardReader()
        for (name in listOf("v5_020.png", "v4_060.png", "ex4.png", "blocos.png")) {
            val img = load(name)
            val guess = BoardGeom.guess(img.width, img.height)
            val fit = r.fitGrid(img, guess, 15f, wide = true)
            fun tipos(g: BoardGeom) = r.features(img, g)?.let { val v = r.analyze(it, 15f, r.frozenByBorder(img, g)); "${v.types} tipos, problema=${r.boardProblem(v)}" } ?: "fora"
            println("[auto] $name ${img.width}x${img.height}: estimativa $guess -> ${tipos(guess)} | ajustada $fit -> ${tipos(fit)}")
        }
    }

    @Test fun ajusteLargo_corrigeGradeDeslocada() {
        val img = load("v5_020.png")
        val r = BoardReader()
        for ((dx, dy) in listOf(0 to 120, 0 to -150, 60 to 100, -80 to -80)) {
            val wrong = BoardGeom(14 + dx, 1208 + dy, 1052)
            val curto = r.fitGrid(img, wrong, 15f, wide = false)
            val largo = r.fitGrid(img, wrong, 15f, wide = true)
            fun tipos(g: BoardGeom) = r.features(img, g)?.let { r.analyze(it, 15f, r.frozenByBorder(img, g)).types } ?: -1
            println("[ajuste] desvio ($dx,$dy): curto -> $curto tipos=${tipos(curto)} | largo -> $largo tipos=${tipos(largo)}")
        }
    }

    @Test fun video4_e_prints() {
        val g = BoardGeom(20, 1364, 1240)
        val learner = BattleLearner(BoardReader())
        for (t in listOf("030", "060", "150")) describe("v4_$t", load("v4_$t.png"), g, learner)
        describe("ex4", load("ex4.png"), g, BattleLearner(BoardReader()))
        describe("blocos", load("blocos.png"), g, BattleLearner(BoardReader()))
    }

    @Test fun genesect_metalENuvem() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val l = BattleLearner(BoardReader())
        for (n in listOf("v41_14", "v41_19", "v41_27", "v41_51")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            println("GEN geom ${g.left} ${g.top} ${g.size}")
            describe("GEN $n", img, g, null)
            val r = BoardReader(); val f = r.features(img, g)!!
            val sb = StringBuilder()
            for (i in 0 until 36) { val e = Dex.identify(f[i]); sb.append((e?.name ?: "-").take(9).padEnd(10)); if (i % 6 == 5) sb.append("\n") }
            println("GEN ident:\n$sb")
            println("GEN [batalha] $n: ${dexLearn("$n.png")}")
        }
    }

    @Test fun megaCharizardY_depoisDeEvoluir() {
        Dex.loadFrom(File("src/main/assets/dex.json").readText(), File("src/main/assets/sprites.bin").readBytes())
        val base = Dex.findByText("Charizard")!!
        val megas = Dex.megasOf(base)
        println("MEGA base=${base.name} megas=${megas.map { it.name }}")
        check(megas.size == 2) { "Charizard tem de ter 2 Megas (X e Y)" }
        check(megas.all { it.baseName == "Charizard" })
        for (n in listOf("v42_50", "v42_56", "v42_60")) {
            val img = load("$n.png"); val g = BoardGeom.guess(img.width, img.height)
            val r = BoardReader(); val f = r.features(img, g)!!
            val sb = StringBuilder(); var hits = 0
            for (i in 0 until 36) {
                val m = Dex.megaMatch(base, f[i])
                val e = Dex.identify(f[i])
                if (m != null) hits++
                sb.append((if (m != null) "M" + m.name.takeLast(1) else (e?.name ?: "-").take(5)).padEnd(7)); if (i % 6 == 5) sb.append("\n")
            }
            println("MEGA $n acertos=$hits\n$sb")
            if (n == "v42_60") check(hits == 4) { "v42_60 tem exatamente 4 Mega Charizard Y; achou $hits" }
        }
    }
}

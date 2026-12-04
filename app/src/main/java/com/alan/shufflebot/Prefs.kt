package com.alan.shufflebot

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("bot", Context.MODE_PRIVATE)

    var boardLeft: Int
        get() = sp.getInt("left", -1)
        set(v) = sp.edit().putInt("left", v).apply()
    var boardTop: Int
        get() = sp.getInt("top", -1)
        set(v) = sp.edit().putInt("top", v).apply()
    var boardSize: Int
        get() = sp.getInt("size", 0)
        set(v) = sp.edit().putInt("size", v).apply()

    /** Tempo segurando o dedo antes/depois de arrastar (ms). 0 = arrasto simples. */
    var holdMs: Int
        get() = sp.getInt("hold", 40)
        set(v) = sp.edit().putInt("hold", v).apply()
    /** Duração do arrasto (ms). */
    var moveMs: Int
        get() = sp.getInt("move", 120)
        set(v) = sp.edit().putInt("move", v).apply()
    /** Pausa depois de cada jogada (ms). */
    var afterMoveMs: Int
        get() = sp.getInt("after2", 0)
        set(v) = sp.edit().putInt("after2", v).apply()
    /** Diferença máxima para considerar duas casas o mesmo Pokémon. */
    var threshold: Int
        get() = sp.getInt("thr2", 15)
        set(v) = sp.edit().putInt("thr2", v).apply()
    /** Esperar as peças pararem de cair antes de jogar (mais seguro, um pouco mais lento). */
    var waitStable: Boolean
        get() = sp.getBoolean("stable2", false)
        set(v) = sp.edit().putBoolean("stable2", v).apply()

    /** Usar a Shuffle Dex (tipo, habilidades, Mega) para escolher as jogadas. */
    var useDex: Boolean
        get() = sp.getBoolean("dex", true)
        set(v) = sp.edit().putBoolean("dex", v).apply()

    /** Captura contínua da tela (mais rápida; pede permissão de captura ao iniciar). */
    var fastCapture: Boolean
        get() = sp.getBoolean("fastCap2", false)
        set(v) = sp.edit().putBoolean("fastCap2", v).apply()

    /** Repositório privado (dono/nome) que recebe os registros das batalhas, e a chave de acesso a ele. */
    var dataRepo: String
        get() = sp.getString("dataRepo", "") ?: ""
        set(v) = sp.edit().putString("dataRepo", v).apply()
    var dataToken: String
        get() = sp.getString("dataToken", "") ?: ""
        set(v) = sp.edit().putString("dataToken", v).apply()
    /** Ajuste automático do arrasto: quantos degraus mais curto que o configurado, e se já achou o limite. */
    var gestStep: Int
        get() = sp.getInt("gestStep", 0)
        set(v) = sp.edit().putInt("gestStep", v).apply()
    var gestLocked: Boolean
        get() = sp.getBoolean("gestLocked3", false)
        set(v) = sp.edit().putBoolean("gestLocked3", v).apply()
    var gestBad: Int
        get() = sp.getInt("gestBad2", 0)
        set(v) = sp.edit().putInt("gestBad2", v).apply()
    /** Pacote do jogo (aprendido quando uma batalha é reconhecida) e se o painel some fora dele. */
    var gamePkg: String
        get() = sp.getString("gamePkg", "") ?: ""
        set(v) = sp.edit().putString("gamePkg", v).apply()
    var hideOutside: Boolean
        get() = sp.getBoolean("hideOutside", true)
        set(v) = sp.edit().putBoolean("hideOutside", v).apply()
    var abCount: Int
        get() = sp.getInt("abCount", 0)
        set(v) = sp.edit().putInt("abCount", v).apply()
    var panelX: Int
        get() = sp.getInt("px", 20)
        set(v) = sp.edit().putInt("px", v).apply()
    var panelY: Int
        get() = sp.getInt("py", 200)
        set(v) = sp.edit().putInt("py", v).apply()

    /** Posição da moldura de calibração (coordenadas da janela flutuante). */
    var frameX: Int
        get() = sp.getInt("fx", -1)
        set(v) = sp.edit().putInt("fx", v).apply()
    var frameY: Int
        get() = sp.getInt("fy", -1)
        set(v) = sp.edit().putInt("fy", v).apply()

    /** Time marcado: lista de (papel, aparência média da espécie). */
    var team: List<Pair<Role, FloatArray>>
        get() {
            val raw = sp.getString("team2", "") ?: ""
            if (raw.isBlank()) return emptyList()
            return raw.split(";").mapNotNull { e ->
                val parts = e.split(":")
                if (parts.size != 2) return@mapNotNull null
                val role = runCatching { Role.valueOf(parts[0]) }.getOrNull() ?: return@mapNotNull null
                val f = parts[1].split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
                Pair(role, f)
            }
        }
        set(v) = sp.edit().putString("team2", v.joinToString(";") { (r, f) ->
            r.name + ":" + f.joinToString(",") { "%.1f".format(java.util.Locale.US, it) }
        }).apply()

    /** true só quando VOCÊ salvou a grade pelo botão Calibrar. Ajustes automáticos nunca são salvos. */
    var manualGrid: Boolean
        get() = sp.getBoolean("manualGrid", false)
        set(v) = sp.edit().putBoolean("manualGrid", v).apply()

    fun geom(): BoardGeom? =
        if (boardSize > 0 && boardLeft >= 0 && boardTop >= 0) BoardGeom(boardLeft, boardTop, boardSize) else null
}

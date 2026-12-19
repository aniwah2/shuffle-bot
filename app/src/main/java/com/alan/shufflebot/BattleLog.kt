package com.alan.shufflebot

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale

/**
 * Registro de UMA batalha: cada arrasto (tabuleiro que o bot leu, jogada, se o jogo aceitou), quanto tempo
 * ficou em cada estado (jogando / sem jogada / animação / esperando cascata) e amostras dos momentos ruins.
 * No fim vira um placar no painel e um arquivo JSON pequeno, que pode ser enviado para um repositório privado.
 */
class BattleLog(private val build: String, private val device: String, private val w: Int, private val h: Int) {
    val start = System.currentTimeMillis()
    @Volatile var opponent: String? = null
    @Volatile var mode = 0                       // 1 tempo, 2 jogadas
    @Volatile var team: List<String> = emptyList()
    @Volatile var fastCapture = false
    @Volatile var capNote = ""
    @Volatile var rule = ""
    @Volatile var holdMs = 0
    @Volatile var moveMs = 0
    var drags = 0; private set
    var accepted = 0; private set
    var rejected = 0; private set
    private var frames = 0
    private val kinds = HashMap<String, IntArray>()          // tipo de jogada -> [aceitas, recusadas]
    private val timeMs = HashMap<String, Long>()
    private var cat = "espera"; private var catSince = start
    private val events = JSONArray()
    private val samples = JSONArray()
    private val idx = IdentityHashMap<Any, Int>()
    private var lastMoveAt = 0L
    private var firstOk = false
    // Só o MIOLO da batalha entra no placar: do 1º ao último arrasto aceito. A abertura e, principalmente,
    // os ~7 s entre a última jogada e o "CLEAR" aparecer eram somados como "animação" e inflavam o número.
    private var snapFirst: Map<String, Long>? = null; private var snapLast: Map<String, Long>? = null
    private var tFirstOk = 0L; private var tLastOk = 0L
    private fun snap(): Map<String, Long> { state0(); return HashMap(timeMs) }
    private fun state0() { val now = System.currentTimeMillis(); timeMs[cat] = (timeMs[cat] ?: 0L) + (now - catSince); catSince = now }
    var lateOk = 0; private set          // depois da primeira jogada aceita (a abertura da batalha não conta)
    var lateRej = 0; private set
    private var rejSamples = 0; private var semSamples = 0
    private var semBoard = ""; private var semSince = 0L; private var semEvent: JSONObject? = null; private var semStallSampled = false

    private fun t() = System.currentTimeMillis() - start

    @Synchronized fun frame() { frames++ }

    /** Estado atual do bot (vem do texto do painel). */
    @Synchronized fun state(msg: String) {
        val c = when {
            msg.startsWith("Jogando") -> "jogando"
            msg.startsWith("Sem jogada") -> "sem_jogada"
            msg.contains("Animação") -> "animacao"
            msg.contains("cascata") -> "cascata"
            msg.contains("tocou") -> "usuario"
            else -> "outro"
        }
        val now = System.currentTimeMillis()
        timeMs[cat] = (timeMs[cat] ?: 0L) + (now - catSince)
        // mudança de estado vira evento: mostra depois ONDE estavam as pausas (animação, cascata, sem jogada…)
        if (c != cat && events.length() < 4000) events.put(JSONObject().put("t", now - start).put("k", "st").put("c", c).put("m", msg.take(48)))
        cat = c; catSince = now
    }

    @Synchronized fun drag(mv: Any, from: Int, to: Int, score: Int, kind: String, board: String) {
        drags++
        val now = t()
        idx[mv] = events.length()
        events.put(JSONObject().put("t", now).put("k", "mv").put("f", from).put("to", to).put("s", score)
            .put("kind", kind).put("b", board).put("dt", if (lastMoveAt == 0L) 0 else now - lastMoveAt))
        lastMoveAt = now
    }

    /** O jogo aceitou a jogada? [before]/[after]: o que o bot via antes e depois (guardado só nas recusadas). */
    private val okIdx = java.util.IdentityHashMap<Any, Int>()
    var revoked = 0

    /** A jogada tinha sido contada como aceita, mas a peça voltou para o lugar: vira recusada. */
    @Synchronized fun revoke(mv: Any) {
        val i = okIdx.remove(mv) ?: return
        val e = events.optJSONObject(i) ?: return
        e.put("ok", false).put("voltou", true)
        val k = kinds.getOrPut(e.optString("kind", "normal")) { IntArray(2) }
        if (k[0] > 0) k[0]--; k[1]++
        if (accepted > 0) accepted--; rejected++; revoked++
        if (lateOk > 0) lateOk--; lateRej++
    }

    @Synchronized fun result(mv: Any, ok: Boolean, before: Array<FloatArray>? = null, after: Array<FloatArray>? = null) {
        val i = idx.remove(mv) ?: return
        if (ok) okIdx[mv] = i
        val e = events.optJSONObject(i) ?: return
        e.put("ok", ok)
        val k = kinds.getOrPut(e.optString("kind", "normal")) { IntArray(2) }
        if (ok) {
            accepted++; k[0]++; lateOk++
            if (!firstOk) { firstOk = true; snapFirst = snap(); tFirstOk = t() }
            snapLast = snap(); tLastOk = t()
        } else { rejected++; k[1]++; if (firstOk) lateRej++ }
        if (!ok && firstOk && rejSamples < 3 && before != null) {
            rejSamples++
            samples.put(JSONObject().put("t", e.optLong("t")).put("k", "recusada").put("ev", i)
                .put("antes", pack(before)).put("depois", after?.let { pack(it) }))
        }
    }

    /**
     * Sem jogada. Prints seguidos com o MESMO tabuleiro viram um evento só (com a duração). Guarda foto do
     * primeiro e, principalmente, de cada travada longa (mesmo tabuleiro parado por mais de 1,5 s).
     */
    @Synchronized fun noMove(board: String, feats: Array<FloatArray>, jpg: () -> String?) {
        val now = t()
        if (board == semBoard && semEvent != null && now - (semEvent!!.optLong("ate", semSince)) < 1200) {
            semEvent!!.put("ate", now).put("n", semEvent!!.optInt("n", 1) + 1)
            if (!semStallSampled && now - semSince > 1500 && semSamples < 4) {
                semStallSampled = true; semSamples++
                samples.put(JSONObject().put("t", now).put("k", "travado").put("desde", semSince).put("b", board).put("antes", pack(feats)).put("jpg", jpg()))
            }
            return
        }
        semBoard = board; semSince = now; semStallSampled = false
        semEvent = JSONObject().put("t", now).put("k", "sem").put("b", board).also { events.put(it) }
        if (semSamples < 1) { semSamples++; samples.put(JSONObject().put("t", now).put("k", "sem_jogada").put("b", board).put("antes", pack(feats)).put("jpg", jpg())) }
    }

    private fun pack(f: Array<FloatArray>): String {
        val n = f.firstOrNull()?.size ?: 0
        val out = ByteArray(f.size * n)
        for (i in f.indices) for (j in 0 until n) out[i * n + j] = f[i][j].toInt().coerceIn(0, 255).toByte()
        return android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP)
    }

    @Synchronized fun summary(): String {
        state(cat)
        val a = snapFirst; val z = snapLast
        fun mid(k: String) = if (a == null || z == null) 0f else ((z[k] ?: 0L) - (a[k] ?: 0L)) / 1000f
        val play = (tLastOk - tFirstOk) / 1000f
        val judged = lateOk + lateRej
        val pct = if (judged > 0) lateOk * 100 / judged else 0
        val rate = if (play > 0.5f) lateOk / play else 0f
        fun s(k: String) = String.format(Locale.US, "%.0f", mid(k))
        return "📊 $lateOk confirmadas de $judged (${pct}%) • " + String.format(Locale.US, "%.1f", rate) + "/s em ${play.toInt()} s de jogo\n" +
            "parado no meio: sem jogada ${s("sem_jogada")}s • animação do jogo ${s("animacao")}s" + (if (mid("cascata") >= 1f) " • cascata ${s("cascata")}s" else "")
    }

    @Synchronized fun toJson(result: String): JSONObject {
        state(cat)
        val o = JSONObject()
        o.put("v", 1).put("build", build).put("device", device).put("w", w).put("h", h)
        o.put("inicio", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date(start)))
        o.put("dur_ms", t()).put("resultado", result).put("inimigo", opponent).put("modo", mode)
        o.put("time", JSONArray(team)).put("captura_rapida", fastCapture).put("captura_nota", capNote).put("regra", rule).put("segurar_ms", holdMs).put("arrasto_ms", moveMs)
        o.put("frames", frames).put("arrastos", drags).put("aceitas", accepted).put("recusadas", rejected)
        val ks = JSONObject(); for ((k, v) in kinds) ks.put(k, JSONArray().put(v[0]).put(v[1])); o.put("tipos", ks)
        val ts = JSONObject(); for ((k, v) in timeMs) ts.put(k, v); o.put("tempo_ms", ts)
        o.put("miolo_ms", tLastOk - tFirstOk)
        o.put("eventos", events).put("amostras", samples)
        return o
    }

    fun fileName(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(start)) + "-" + device.replace(Regex("[^A-Za-z0-9]+"), "_") + ".json"

    companion object {
        /** Envia um arquivo para o repositório de dados (API de conteúdo do GitHub). Retorna null se deu certo, ou o erro. */
        fun upload(repo: String, token: String, path: String, bytes: ByteArray): String? = try {
            val c = URL("https://api.github.com/repos/$repo/contents/$path").openConnection() as HttpURLConnection
            c.requestMethod = "PUT"; c.doOutput = true; c.connectTimeout = 20_000; c.readTimeout = 90_000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("message", "log $path")
                .put("content", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)).toString()
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            c.disconnect()
            when (code) {
                200, 201 -> null
                422 -> null                                   // já existe: conta como enviado
                401 -> "chave inválida ou vencida (401)"
                403 -> "a chave não tem permissão de escrita neste repositório (403)"
                404 -> "repositório não encontrado ou a chave não enxerga ele (404)"
                else -> "erro $code"
            }
        } catch (e: Exception) { "sem conexão (${e.javaClass.simpleName})" }

        /** Envia os arquivos pendentes da pasta (até [max]); os enviados vão para "enviados/". */
        fun flush(dir: File, repo: String, token: String, max: Int = 8): String? {
            if (repo.isBlank() || token.isBlank()) return "envio não configurado"
            val sent = File(dir, "enviados").apply { mkdirs() }
            var err: String? = null
            for (f in (dir.listFiles { x -> x.isFile && x.name.endsWith(".json") } ?: emptyArray()).sortedBy { it.name }.take(max)) {
                val day = f.name.take(8)
                err = upload(repo, token, "logs/$day/${f.name}", f.readBytes())
                if (err != null) break
                f.renameTo(File(sent, f.name))
            }
            // não deixa a pasta crescer para sempre
            (sent.listFiles() ?: emptyArray()).sortedBy { it.name }.dropLast(40).forEach { it.delete() }
            return err
        }
    }
}

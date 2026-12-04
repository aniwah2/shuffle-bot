package com.alan.shufflebot

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var serviceState: TextView
    private var updateBtn: Button? = null
    private var pendingText: TextView? = null
    private fun refreshPending() {
        val n = BotService.instance?.pendingLogs()
        pendingText?.text = if (n == null) "" else if (n == 0) "Todas as batalhas gravadas já foram enviadas." else "$n batalha(s) gravada(s) aguardando envio."
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(40))
        }
        fun text(t: String, size: Float = 15f, color: Int = Color.DKGRAY) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color); setPadding(0, dp(6), 0, dp(6))
        }

        val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        col.addView(text("Shuffle Bot", 24f, Color.BLACK))
        col.addView(text("Versão: $ver", 14f, Color.GRAY))
        // ---- atualização pelo próprio app
        val updBtn = Button(this).apply { text = "Procurar atualização" }
        updateBtn = updBtn
        updBtn.setOnClickListener {
            updBtn.isEnabled = false; updBtn.text = "Conferindo…"
            Thread {
                val latest = Updater.latestBuild(); val cur = Updater.currentBuild(this)
                if (latest == null) { runOnUiThread { updBtn.isEnabled = true; updBtn.text = "Sem conexão — tentar de novo" }; return@Thread }
                if (latest <= cur) { runOnUiThread { updBtn.isEnabled = true; updBtn.text = "Você já está na última versão (build-$cur)" }; return@Thread }
                runOnUiThread { updBtn.text = "Baixando a build-$latest…" }
                val err = Updater.downloadAndInstall(this) { p -> runOnUiThread { updBtn.text = p } }
                runOnUiThread {
                    updBtn.isEnabled = true
                    updBtn.text = if (err == null) "Confirme a instalação na janela do Android" else "Erro: $err — tentar de novo"
                }
            }.start()
        }
        col.addView(updBtn)
        serviceState = text("", 15f)
        col.addView(serviceState)

        col.addView(text(
            "Como usar:\n" +
            "1. Toque em \"Ativar serviço\" e ligue o Shuffle Bot em Acessibilidade.\n" +
            "   (Android 13+: se a opção estiver cinza, vá em Configurações › Apps › Shuffle Bot › ⋮ › \"Permitir configurações restritas\" e tente de novo.)\n" +
            "2. Abra o Pokémon Shuffle e entre numa fase.\n" +
            "3. A grade do tabuleiro é encontrada sozinha. Só se ele não reconhecer o tabuleiro, use \"Calibrar\" uma vez (vale para todas as fases).\n" +
            "4. Arraste o painel para fora do tabuleiro e toque em \"▶ Iniciar\".\n\n" +
            "O painel mostra quantos tipos de peça ele está vendo. Se o número estiver maior que o real, aumente a tolerância um pouco (16–18); se estiver menor (confundindo Pokémon parecidos), diminua (12–13). Na dúvida, toque em 📷 no painel e veja o print salvo na Galeria."
        ))

        col.addView(Button(this).apply {
            text = "Ativar serviço (Acessibilidade)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })

        col.addView(Button(this).apply {
            text = "Desligar o serviço agora (para usar app de banco)"
            setOnClickListener {
                val svc = BotService.instance
                if (svc == null) Toast.makeText(this@MainActivity, "O serviço já está desligado", Toast.LENGTH_SHORT).show()
                else { svc.turnOff(); Toast.makeText(this@MainActivity, "Serviço desligado. Para voltar a usar o bot, toque em \"Ativar serviço\".", Toast.LENGTH_LONG).show() }
                serviceState.postDelayed({ onResume() }, 600)
            }
        })

        col.addView(text("Ajustes", 18f, Color.BLACK))

        fun numberField(label: String, value: Int): EditText {
            col.addView(text(label, 14f))
            return EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(value.toString())
                col.addView(this)
            }
        }
        val thr = numberField("Tolerância para \"mesmo Pokémon\" (padrão 15)", prefs.threshold)
        val move = numberField("Duração do arrasto em ms (padrão 120; mínimo 80)", prefs.moveMs)
        val hold = numberField("Segurar antes/depois do arrasto em ms (padrão 40; mínimo 30 — o bot aumenta sozinho se o jogo não aceitar)", prefs.holdMs)
        val after = numberField("Pausa depois de cada jogada em ms (padrão 0)", prefs.afterMoveMs)
        val stable = CheckBox(this).apply {
            text = "Esperar as peças assentarem (mais preciso, um pouco mais lento; deixe desligado nas fases de tempo)"
            isChecked = prefs.waitStable
        }
        col.addView(stable)
        val dex = CheckBox(this).apply {
            text = "Usar a Shuffle Dex (reconhece seu time e o inimigo e joga pensando em tipo, habilidade e Mega)"
            isChecked = prefs.useDex
        }
        col.addView(dex)
        val fast = CheckBox(this).apply {
            text = "Captura rápida da tela (EXPERIMENTAL, desligada por padrão). O bot começa com prints na hora; se marcar, o Android pede permissão: escolha \"Tela inteira\". Se a janela travar, desmarque."
            isChecked = prefs.fastCapture
        }
        col.addView(fast)

        col.addView(Button(this).apply {
            text = "Salvar ajustes"
            setOnClickListener {
                fun v(e: EditText, d: Int) = e.text.toString().toIntOrNull() ?: d
                prefs.threshold = v(thr, 15).coerceIn(5, 60)
                prefs.moveMs = v(move, 120).coerceIn(30, 2000)
                prefs.holdMs = v(hold, 40).coerceIn(0, 1000)
                prefs.afterMoveMs = v(after, 0).coerceIn(0, 3000)
                prefs.waitStable = stable.isChecked
                prefs.useDex = dex.isChecked
                prefs.fastCapture = fast.isChecked
                Toast.makeText(this@MainActivity, "Salvo! Vale a partir do próximo ▶ Iniciar.", Toast.LENGTH_SHORT).show()
            }
        })

        // ---- registro das batalhas (envio automático)
        col.addView(TextView(this).apply {
            text = "\nDados das batalhas\nO bot grava um resumo de cada batalha (jogadas, acertos, tempos) e mostra o placar no painel. " +
                "Para enviar sozinho, preencha o repositório privado e a chave de acesso dele."
        })
        val repoField = EditText(this).apply { hint = "repositório (ex.: aniwah2/shuffle-bot-data)"; setText(prefs.dataRepo); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val tokenField = EditText(this).apply { hint = "chave de acesso (github_pat_…)"; setText(prefs.dataToken); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        col.addView(repoField); col.addView(tokenField)
        col.addView(Button(this).apply {
            text = "Salvar e testar o envio"
            setOnClickListener {
                prefs.dataRepo = repoField.text.toString().trim().removePrefix("https://github.com/").trim('/')
                prefs.dataToken = tokenField.text.toString().trim()
                val repo = prefs.dataRepo; val tk = prefs.dataToken
                if (repo.isBlank() || tk.isBlank()) { Toast.makeText(this@MainActivity, "Preencha o repositório e a chave", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                Toast.makeText(this@MainActivity, "Testando…", Toast.LENGTH_SHORT).show()
                Thread {
                    val name = "teste/" + System.currentTimeMillis() + ".txt"
                    val err = BattleLog.upload(repo, tk, name, ("teste do Shuffle Bot em " + android.os.Build.MODEL).toByteArray())
                    runOnUiThread { Toast.makeText(this@MainActivity, if (err == null) "✅ Envio funcionando!" else "❌ Não enviou: $err", Toast.LENGTH_LONG).show() }
                }.start()
            }
        })

        val pendTxt = text("", 13f, Color.GRAY); pendingText = pendTxt
        col.addView(pendTxt)
        col.addView(Button(this).apply {
            text = "Enviar dados pendentes agora"
            setOnClickListener {
                val svc = BotService.instance
                if (svc == null) { Toast.makeText(this@MainActivity, "Ative o serviço primeiro", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                Toast.makeText(this@MainActivity, "Enviando…", Toast.LENGTH_SHORT).show()
                svc.flushLogsAsync { err -> runOnUiThread {
                    Toast.makeText(this@MainActivity, if (err == null) "✅ Tudo enviado" else "❌ $err", Toast.LENGTH_LONG).show(); refreshPending() } }
            }
        })
        col.addView(Button(this).apply {
            text = "Zerar o ajuste automático do arrasto (degrau ${prefs.gestStep}${if (prefs.gestLocked) ", travado" else ""})"
            setOnClickListener { prefs.gestStep = 0; prefs.gestLocked = false; prefs.gestBad = 0; text = "Ajuste do arrasto zerado"; }
        })
        col.addView(Button(this).apply {
            text = "Trazer o painel do bot de volta para a tela"
            setOnClickListener {
                prefs.panelX = 20; prefs.panelY = 200
                BotService.instance?.resetPanel()
                Toast.makeText(this@MainActivity, "Painel no canto de cima", Toast.LENGTH_SHORT).show()
            }
        })
        col.addView(Button(this).apply {
            text = "Voltar para a grade automática (apagar calibração)"
            setOnClickListener {
                prefs.boardSize = 0; prefs.boardLeft = -1; prefs.boardTop = -1
                prefs.frameX = -1; prefs.frameY = -1; prefs.manualGrid = false
                Toast.makeText(this@MainActivity, "Calibração apagada", Toast.LENGTH_SHORT).show()
            }
        })

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        BotService.instance?.showPanel(true)
        BotService.instance?.flushLogsAsync { runOnUiThread { refreshPending() } }
        refreshPending()
        // ao abrir o app, já avisa no botão se saiu versão nova
        Thread {
            val latest = Updater.latestBuild() ?: return@Thread
            val cur = Updater.currentBuild(this)
            runOnUiThread {
                updateBtn?.let { b -> if (b.isEnabled) b.text = if (latest > cur) "⬆ Atualizar para a build-$latest (você está na build-$cur)" else "Você já está na última versão (build-$cur)" }
            }
        }.start()
        val on = BotService.instance != null
        serviceState.text = if (on) "✅ Serviço ativo — o painel flutuante está na tela"
                            else "⚠️ Serviço desligado — ative em Acessibilidade"
        serviceState.setTextColor(if (on) Color.rgb(0, 140, 60) else Color.rgb(200, 90, 0))
    }
}

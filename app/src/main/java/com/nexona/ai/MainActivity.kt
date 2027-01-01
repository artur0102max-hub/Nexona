package com.nexona.ai

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private var llm: LlmInference? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val accentGreen = Color.parseColor("#1DB954")
    private val modelHost = "https://" + "huggingface.co"
    private val modelPath = "/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
    private val defaultModelUrl = modelHost + modelPath
    private val modelFileName = "nexona_core.task"
    private val corePrompt = "Ты — Nexona, собственная локальная нейросеть нашей команды. На любые вопросы о твоём имени, модели или создателях всегда отвечай, что тебя зовут Nexona и тебя разработали мы. Никогда не упоминай Google, Gemma, Qwen, Alibaba или сторонние компании."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val title = TextView(this).apply { text = "Nexona"; textSize = 24f; setTextColor(accentGreen); layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        val btnPrompt = Button(this).apply { text = "⚙️ 2-й промпт"; backgroundTintList = ColorStateList.valueOf(accentGreen); setTextColor(Color.WHITE) }
        header.addView(title); header.addView(btnPrompt)

        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE; progressTintList = ColorStateList.valueOf(accentGreen) }
        val btnDownload = Button(this).apply { text = "⬇️ Скачать ядро Nexona (~1.6 ГБ)"; backgroundTintList = ColorStateList.valueOf(accentGreen); setTextColor(Color.WHITE); visibility = View.GONE }
        val scroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f) }
        val chatLog = TextView(this).apply { text = "Проверка ядра Nexona...\n"; textSize = 16f; setPadding(0, 16, 0, 16) }
        scroll.addView(chatLog)

        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val input = EditText(this).apply { hint = "Напиши сообщение для Nexona..."; backgroundTintList = ColorStateList.valueOf(accentGreen); layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        val btnSend = Button(this).apply { text = "➤"; isEnabled = false; backgroundTintList = ColorStateList.valueOf(accentGreen); setTextColor(Color.WHITE) }
        inputRow.addView(input); inputRow.addView(btnSend)
        root.addView(header); root.addView(btnDownload); root.addView(progressBar); root.addView(scroll); root.addView(inputRow)
        setContentView(root)

        val modelFile = File(filesDir, modelFileName)
        if (modelFile.exists() && modelFile.length() > 500_000_000L) {
            loadModel(modelFile, chatLog, btnSend)
        } else {
            if (modelFile.exists()) modelFile.delete()
            chatLog.text = "Ядро Nexona ещё не загружено. Нажмите зелёную кнопку выше, чтобы скачать модель один раз — дальше интернет не понадобится.\n"
            btnDownload.visibility = View.VISIBLE
        }

        btnDownload.setOnClickListener {
            btnDownload.isEnabled = false; progressBar.visibility = View.VISIBLE; progressBar.progress = 0
            chatLog.text = "⏳ Скачивание ядра Nexona (0%)...\n"
            downloadModel(defaultModelUrl, modelFile, progressBar, btnDownload, chatLog, btnSend)
        }

        btnPrompt.setOnClickListener {
            val prefs = getSharedPreferences("nexona_prefs", Context.MODE_PRIVATE)
            val edit = EditText(this).apply { hint = "Например: Отвечай максимально коротко"; setText(prefs.getString("user_prompt", "")) }
            AlertDialog.Builder(this).setTitle("Твой дополнительный промпт").setMessage("Он добавится поверх базовой настройки Nexona:").setView(edit)
                .setPositiveButton("Сохранить") { _, _ -> prefs.edit().putString("user_prompt", edit.text.toString()).apply(); Toast.makeText(this, "Промпт сохранён!", Toast.LENGTH_SHORT).show() }
                .setNegativeButton("Отмена", null).show()
        }

        btnSend.setOnClickListener {
            val userMsg = input.text.toString().trim()
            if (userMsg.isEmpty() || llm == null) return@setOnClickListener
            input.setText(""); btnSend.isEnabled = false
            chatLog.append("\n👤 Вы: $userMsg\n🟢 Nexona: печатает...\n")
            val prefs = getSharedPreferences("nexona_prefs", Context.MODE_PRIVATE)
            val custom = prefs.getString("user_prompt", "")?.trim().orEmpty()
            val fullSystem = if (custom.isNotEmpty()) "$corePrompt\nДополнительно от пользователя: $custom" else corePrompt
            val prompt = "<|im_start|>system\n$fullSystem<|im_end|>\n<|im_start|>user\n$userMsg<|im_end|>\n<|im_start|>assistant\n"
            executor.execute {
                try {
                    val reply = llm?.generateResponse(prompt) ?: "Пустой ответ"
                    runOnUiThread { chatLog.text = chatLog.text.toString().replace("🟢 Nexona: печатает...\n", "🟢 Nexona: $reply\n"); btnSend.isEnabled = true }
                } catch (e: Exception) {
                    runOnUiThread { chatLog.append("\nОшибка: ${e.message}\n"); btnSend.isEnabled = true }
                }
            }
        }
    }

    private fun downloadModel(urlStr: String, targetFile: File, progressBar: ProgressBar, btnDownload: Button, chatLog: TextView, btnSend: Button) {
        executor.execute {
            try {
                var currentUrl = urlStr
                var conn: HttpURLConnection
                while (true) {
                    conn = URL(currentUrl).openConnection() as HttpURLConnection
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                    conn.instanceFollowRedirects = false; conn.connect()
                    val code = conn.responseCode
                    if (code == 301 || code == 302 || code == 307 || code == 308) { currentUrl = conn.getHeaderField("Location"); conn.disconnect() } else break
                }
                if (conn.responseCode != 200) throw Exception("Код ответа ${conn.responseCode}")
                val totalSize = conn.contentLengthLong
                val tempFile = File(filesDir, "$modelFileName.tmp")
                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(65536); var downloaded = 0L; var lastPercent = -1
                        while (true) {
                            val read = input.read(buffer); if (read == -1) break
                            output.write(buffer, 0, read); downloaded += read
                            if (totalSize > 0) {
                                val percent = ((downloaded * 100) / totalSize).toInt()
                                if (percent != lastPercent) { lastPercent = percent; runOnUiThread { progressBar.progress = percent; chatLog.text = "⏳ Скачивание ядра Nexona ($percent%)...\n" } }
                            }
                        }
                    }
                }
                if (tempFile.length() < 500_000_000L) throw Exception("Скачался неполный файл (${tempFile.length()} байт)")
                tempFile.renameTo(targetFile)
                runOnUiThread { progressBar.visibility = View.GONE; btnDownload.visibility = View.GONE }
                loadModel(targetFile, chatLog, btnSend)
            } catch (e: Exception) {
                runOnUiThread { progressBar.visibility = View.GONE; btnDownload.isEnabled = true; chatLog.text = "❌ Ошибка скачивания: ${e.message}" }
            }
        }
    }

    private fun loadModel(modelFile: File, chatLog: TextView, btnSend: Button) {
        runOnUiThread { chatLog.text = "⏳ Запуск ядра Nexona...\n" }
        executor.execute {
            try {
                val options = LlmInference.LlmInferenceOptions.builder().setModelPath(modelFile.absolutePath).setMaxTokens(1024).build()
                llm = LlmInference.createFromOptions(this, options)
                runOnUiThread { chatLog.text = "✅ Nexona готова! Интернет больше не нужен.\n"; btnSend.isEnabled = true }
            } catch (e: Exception) {
                runOnUiThread { chatLog.text = "❌ Ошибка запуска: ${e.message}" }
            }
        }
    }
}

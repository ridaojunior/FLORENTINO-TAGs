package com.florentino.nfcwriter

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.TextView
import java.nio.charset.Charset
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private enum class Mode { READ, URL, TEXT, COPY, MEMORY, ERASE, PASSWORD, LOCK, PIX }

    private var nfcAdapter: NfcAdapter? = null
    private var mode = Mode.READ
    /** true quando o usuário clicou em "Aguardar tag" e a próxima tag será usada na operação. */
    private var armed = false

    private val io = Executors.newSingleThreadExecutor()

    /** Cópia: 0 = parada, 1 = aguardando origem, 2 = aguardando destino. */
    @Volatile private var copyStep = 0
    @Volatile private var copySource: NdefMessage? = null
    @Volatile private var copySourceUid: String? = null
    private lateinit var btnCopyStart: Button
    private lateinit var etPwd: EditText
    private lateinit var etPack: EditText
    private lateinit var rbPwdSet: RadioButton

    private lateinit var tvOutput: TextView
    private lateinit var etUrl: EditText
    private lateinit var etText: EditText
    private lateinit var panels: Map<Mode, View>
    private lateinit var tabs: Map<Mode, Button>
    private lateinit var menuScroll: View
    private lateinit var screenFunction: View
    private var inMenu = true
    private lateinit var waitButtons: List<Button>
    private lateinit var etPixKey: EditText
    private lateinit var etPixName: EditText
    private lateinit var etPixCity: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvOutput = findViewById(R.id.tvOutput)
        etUrl = findViewById(R.id.etUrl)
        etText = findViewById(R.id.etText)

        panels = mapOf(
            Mode.READ to findViewById(R.id.panelRead),
            Mode.URL to findViewById(R.id.panelUrl),
            Mode.TEXT to findViewById(R.id.panelText),
            Mode.COPY to findViewById(R.id.panelCopy),
            Mode.MEMORY to findViewById(R.id.panelMemory),
            Mode.ERASE to findViewById(R.id.panelErase),
            Mode.PASSWORD to findViewById(R.id.panelPassword),
            Mode.LOCK to findViewById(R.id.panelLock),
            Mode.PIX to findViewById(R.id.panelPix),
        )
        tabs = mapOf(
            Mode.READ to findViewById(R.id.tabRead),
            Mode.URL to findViewById(R.id.tabUrl),
            Mode.TEXT to findViewById(R.id.tabText),
            Mode.COPY to findViewById(R.id.tabCopy),
            Mode.MEMORY to findViewById(R.id.tabMemory),
            Mode.ERASE to findViewById(R.id.tabErase),
            Mode.PASSWORD to findViewById(R.id.tabPassword),
            Mode.LOCK to findViewById(R.id.tabLock),
            Mode.PIX to findViewById(R.id.tabPix),
        )
        tabs.forEach { (m, b) -> b.setOnClickListener { selectMode(m) } }

        val btnUrl = findViewById<Button>(R.id.btnWaitUrl)
        val btnText = findViewById<Button>(R.id.btnWaitText)
        val btnErase = findViewById<Button>(R.id.btnWaitErase)
        val btnLock = findViewById<Button>(R.id.btnWaitLock)
        val btnPwd = findViewById<Button>(R.id.btnWaitPwd)
        val btnPix = findViewById<Button>(R.id.btnWaitPix)
        etPixKey = findViewById(R.id.etPixKey)
        etPixName = findViewById(R.id.etPixName)
        etPixCity = findViewById(R.id.etPixCity)
        btnPix.setOnClickListener {
            try {
                val p = buildPixPayload(etPixKey.text.toString(), etPixName.text.toString(), etPixCity.text.toString())
                arm("Aproxime a tag para GRAVAR o Pix.\n\nPayload:\n$p")
            } catch (e: IllegalArgumentException) {
                showOutput("ERRO: ${e.message}")
            }
        }
        waitButtons = listOf(btnUrl, btnText, btnErase, btnPwd, btnLock, btnPix)
        btnCopyStart = findViewById(R.id.btnCopyStart)
        etPwd = findViewById(R.id.etPwd)
        etPack = findViewById(R.id.etPack)
        rbPwdSet = findViewById(R.id.rbPwdSet)
        rbPwdSet.setOnCheckedChangeListener { _, set ->
            etPwd.hint = if (set) "Nova senha: 8 dígitos hex (4 bytes)" else "Senha ATUAL: 8 dígitos hex (4 bytes)"
            etPack.visibility = if (set) View.VISIBLE else View.GONE
        }
        btnCopyStart.setOnClickListener {
            copyStep = 1
            copySource = null
            copySourceUid = null
            btnCopyStart.text = "Reiniciar cópia"
            showOutput("Passo 1/2: aproxime a tag de ORIGEM...")
        }
        btnPwd.setOnClickListener { onPasswordClick() }

        btnUrl.setOnClickListener {
            if (etUrl.text.toString().isBlank()) {
                showOutput("Digite a URL antes de aguardar a tag.")
            } else arm("Aproxime a tag para GRAVAR a URL...")
        }
        btnText.setOnClickListener {
            if (etText.text.toString().isEmpty()) {
                showOutput("Digite o texto antes de aguardar a tag.")
            } else arm("Aproxime a tag para GRAVAR o texto...")
        }
        btnErase.setOnClickListener { arm("Aproxime a tag para APAGAR...") }
        btnLock.setOnClickListener { confirmLock() }

        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        menuScroll = findViewById(R.id.menuScroll)
        screenFunction = findViewById(R.id.screenFunction)
        findViewById<Button>(R.id.btnBack).setOnClickListener { showMenu() }
        showMenu()
        if (nfcAdapter == null) {
            showOutput("Este aparelho não possui NFC.")
        }

        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val adapter = nfcAdapter ?: return
        if (!adapter.isEnabled) {
            showOutput("NFC desativado. Ative o NFC nas configurações do aparelho.")
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags
        )
        adapter.enableForegroundDispatch(this, pi, null, null)
    }

    override fun onPause() {
        super.onPause()
        nfcAdapter?.disableForegroundDispatch(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    // ---------------------------------------------------------------- UI

    private fun selectMode(m: Mode) {
        mode = m
        armed = false
        copyStep = 0
        copySource = null
        copySourceUid = null
        btnCopyStart.text = "Iniciar cópia"
        panels.forEach { (k, v) -> v.visibility = if (k == m) View.VISIBLE else View.GONE }
        inMenu = false
        menuScroll.visibility = View.GONE
        screenFunction.visibility = View.VISIBLE
        waitButtons.forEach { it.text = idleText(it) }
        showOutput(
            when (m) {
                Mode.READ -> "Aproxime uma tag para ler."
                Mode.MEMORY -> "Aproxime uma tag para ler a memória."
                else -> ""
            }
        )
    }

    /** Volta ao menu principal, cancelando qualquer operação pendente. */
    private fun showMenu() {
        armed = false
        copyStep = 0
        copySource = null
        copySourceUid = null
        btnCopyStart.text = "Iniciar cópia"
        waitButtons.forEach { it.text = idleText(it) }
        inMenu = true
        screenFunction.visibility = View.GONE
        menuScroll.visibility = View.VISIBLE
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!inMenu) showMenu() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun idleText(b: Button) =
        if (b.id == R.id.btnWaitPix) "GRAVAR NA TAG" else "Aguardar tag"

    private fun arm(message: String) {
        armed = true
        waitButtons.forEach { it.text = "Aguardando tag..." }
        showOutput(message)
    }

    private fun disarm() {
        armed = false
        waitButtons.forEach { it.text = idleText(it) }
    }

    private fun showOutput(s: String) {
        tvOutput.text = s
    }

    private fun confirm(title: String, msg: String, yes: String, onYes: () -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setMessage(msg)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton(yes) { _, _ -> onYes() }
            .show()
    }

    private fun confirmLock() = confirm(
        "Bloquear tag — IRREVERSÍVEL",
        "Esta operação torna a tag SOMENTE LEITURA para sempre. " +
            "Não existe como desfazer: nem apagar nem regravar depois.\n\n" +
            "Certifique-se de que o conteúdo já foi gravado corretamente.\n\n" +
            "Deseja continuar?",
        "Sim, bloquear"
    ) { arm("Aproxime a tag para BLOQUEAR (permanente)...") }

    private fun onPasswordClick() {
        val set = rbPwdSet.isChecked
        val pwd = etPwd.text.toString()
        val pack = etPack.text.toString()
        if (pwd.length != 8) { showOutput("Informe a senha com exatamente 8 dígitos hex."); return }
        if (set && pack.length != 4) { showOutput("Informe o PACK com exatamente 4 dígitos hex."); return }
        if (set) {
            confirm(
                "Definir senha",
                "A tag passará a exigir a senha ${pwd.uppercase()} para qualquer GRAVAÇÃO (a partir da página 4). " +
                    "Se você perder a senha, não conseguirá mais alterar a tag.\n\nContinuar?",
                "Sim, definir"
            ) { arm("Aproxime a tag para DEFINIR a senha...") }
        } else {
            arm("Aproxime a tag para REMOVER a senha...")
        }
    }

    // ---------------------------------------------------------------- NFC

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val action = intent.action
        if (action != NfcAdapter.ACTION_NDEF_DISCOVERED &&
            action != NfcAdapter.ACTION_TECH_DISCOVERED &&
            action != NfcAdapter.ACTION_TAG_DISCOVERED
        ) return

        @Suppress("DEPRECATION")
        val tag: Tag = (if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        else intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)) ?: return

        // evita reprocessar o mesmo intent (ex.: rotação de tela)
        intent.action = null
        onTag(tag)
    }

    private fun onTag(tag: Tag) {
        // Tag aproximada com o menu aberto: abre a leitura (operação passiva, não grava nada).
        if (inMenu) selectMode(Mode.READ)
        val currentMode = mode
        val passive = currentMode == Mode.READ || currentMode == Mode.MEMORY
        if (currentMode == Mode.COPY) {
            if (copyStep == 0) {
                showOutput("Toque em \"Iniciar cópia\" antes de aproximar a tag.")
                return
            }
        } else if (!passive && !armed) {
            showOutput("Toque em \"Aguardar tag\" antes de aproximar a tag.")
            return
        }
        val urlText = etUrl.text.toString().trim()
        val plainText = etText.text.toString()
        val pixKey = etPixKey.text.toString()
        val pixName = etPixName.text.toString()
        val pixCity = etPixCity.text.toString()
        val pwdHex = etPwd.text.toString()
        val packHex = etPack.text.toString()
        val setPwd = rbPwdSet.isChecked
        val step = copyStep
        val storedMsg = copySource
        val storedUid = copySourceUid
        if (!passive && currentMode != Mode.COPY) disarm()

        io.execute {
            val result = try {
                when (currentMode) {
                    Mode.READ -> readTag(tag)
                    Mode.URL -> writeMessage(tag, NdefMessage(arrayOf(uriRecord(urlText))), "URL gravada com sucesso.")
                    Mode.TEXT -> writeMessage(tag, NdefMessage(arrayOf(textRecord(plainText))), "Texto gravado com sucesso.")
                    Mode.ERASE -> writeMessage(tag, emptyMessage(), "Tag apagada com sucesso.")
                    Mode.MEMORY -> readMemory(tag)
                    Mode.COPY -> copyTag(tag, step, storedMsg, storedUid)
                    Mode.PASSWORD -> passwordTag(tag, setPwd, pwdHex, packHex)
                    Mode.LOCK -> lockTag(tag)
                    Mode.PIX -> {
                        val payload = buildPixPayload(pixKey, pixName, pixCity)
                        writeMessage(tag, NdefMessage(arrayOf(textRecord(payload))), "Pix gravado com sucesso.") +
                            "\n\nPayload:\n$payload"
                    }
                }
            } catch (e: Exception) {
                "ERRO: ${e.javaClass.simpleName}: ${e.message ?: "falha na comunicação com a tag"}\n" +
                    "Mantenha a tag encostada no aparelho e tente novamente."
            }
            runOnUiThread { showOutput(result) }
        }
    }

    // ---------------------------------------------------------------- Leitura

    private fun readTag(tag: Tag): String {
        val sb = StringBuilder()
        sb.append("UID: ").append(hex(tag.id, ":")).append('\n')
        sb.append("Tecnologias: ").append(tag.techList.joinToString { it.substringAfterLast('.') }).append("\n\n")

        var typeName: String? = null
        var lockInfo: String? = null
        var ccSize: Int? = null
        var staticLock: ByteArray? = null

        val nfcA = NfcA.get(tag)
        var ntag: NtagType? = null
        if (nfcA != null) {
            try {
                nfcA.connect()
                // Lock bytes estáticos (página 2, bytes 2 e 3) lidos ANTES do GET_VERSION,
                // que em clones pode derrubar a comunicação.
                try { staticLock = readPage(nfcA, 2).copyOfRange(2, 4) } catch (_: Exception) {}
                ntag = detectNtag(nfcA)
                // página 3 = Capability Container; byte 2 * 8 = área de dados em bytes
                val cc = nfcA.transceive(byteArrayOf(0x30, 0x03))
                if (cc.size >= 4 && cc[0] == 0xE1.toByte()) ccSize = (cc[2].toInt() and 0xFF) * 8
                lockInfo = readLockState(nfcA, ntag)
            } catch (_: Exception) {
            } finally {
                try { nfcA.close() } catch (_: Exception) {}
            }
            typeName = ntag?.label
        }

        val ndef = Ndef.get(tag)
        if (typeName == null) {
            typeName = when (ndef?.type) {
                "org.nfcforum.ndef.type1" -> "NFC Forum Tipo 1"
                "org.nfcforum.ndef.type2" -> "NFC Forum Tipo 2 (Ultralight/NTAG)"
                "org.nfcforum.ndef.type3" -> "NFC Forum Tipo 3"
                "org.nfcforum.ndef.type4" -> "NFC Forum Tipo 4"
                else -> if (nfcA != null) "NfcA (tipo desconhecido)" else "Desconhecido"
            }
        }
        sb.append("Tipo: ").append(typeName).append('\n')

        var message: NdefMessage? = null
        if (ndef != null) {
            try {
                ndef.connect()
                message = ndef.ndefMessage
                val max = ndef.maxSize
                val used = message?.toByteArray()?.size ?: 0
                sb.append("Tamanho total (NDEF): ").append(max).append(" bytes\n")
                sb.append("Usado: ").append(used).append(" bytes\n")
                sb.append("Livre: ").append((max - used).coerceAtLeast(0)).append(" bytes\n")
                sb.append("Bloqueada: ").append(lockedText(staticLock, !ndef.isWritable)).append('\n')
            } finally {
                try { ndef.close() } catch (_: Exception) {}
            }
        } else {
            val fmt = NdefFormatable.get(tag)
            ccSize?.let { sb.append("Área de dados: ").append(it).append(" bytes\n") }
            ntag?.let { sb.append("Memória de usuário: ").append(it.userBytes).append(" bytes\n") }
            sb.append("Bloqueada: ").append(lockedText(staticLock, false)).append('\n')
            sb.append(if (fmt != null) "Tag vazia (não formatada, formatável para NDEF)\n" else "Sem suporte a NDEF\n")
        }
        lockInfo?.let { sb.append("Lock bytes: ").append(it).append('\n') }

        sb.append("\nRegistros NDEF:\n")
        val records = message?.records.orEmpty()
        if (records.isEmpty() || (records.size == 1 && records[0].tnf == NdefRecord.TNF_EMPTY)) {
            sb.append("  (nenhum)\n")
        } else {
            records.forEachIndexed { i, r -> sb.append("  ${i + 1}. ").append(describe(r)).append('\n') }
        }
        return sb.toString()
    }

    /** Bloqueada se qualquer bit dos lock bytes estáticos (página 2, bytes 2-3) for diferente de 0, ou se o NDEF não é gravável. */
    private fun lockedText(staticLock: ByteArray?, ndefReadOnly: Boolean): String {
        val anyBit = staticLock?.any { it.toInt() != 0 } == true
        val full = staticLock != null && staticLock.all { it == 0xFF.toByte() }
        return when {
            full -> "Sim"
            anyBit -> "Sim (parcial: lock bytes ${hex(staticLock!!, " ")})"
            ndefReadOnly -> "Sim (somente leitura)"
            staticLock == null -> "Não (lock bytes não lidos)"
            else -> "Não"
        }
    }

    private fun describe(r: NdefRecord): String = try {
        when {
            r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_URI) ->
                "URL: ${r.toUri()}"
            r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_TEXT) -> {
                val p = r.payload
                val status = p[0].toInt() and 0xFF
                val langLen = status and 0x3F
                val cs = if (status and 0x80 == 0) Charsets.UTF_8 else Charsets.UTF_16
                val lang = String(p, 1, langLen, Charsets.US_ASCII)
                "Texto [$lang]: " + String(p, 1 + langLen, p.size - 1 - langLen, cs)
            }
            r.tnf == NdefRecord.TNF_MIME_MEDIA ->
                "MIME ${String(r.type, Charsets.US_ASCII)}: ${String(r.payload, Charsets.UTF_8)}"
            r.tnf == NdefRecord.TNF_EXTERNAL_TYPE ->
                "Externo ${String(r.type, Charsets.US_ASCII)} (${r.payload.size} bytes)"
            else -> "TNF ${r.tnf}, tipo ${hex(r.type, "")} (${r.payload.size} bytes)"
        }
    } catch (e: Exception) {
        "Registro ilegível (${r.payload.size} bytes)"
    }

    // ---------------------------------------------------------------- Escrita

    private fun uriRecord(raw: String): NdefRecord {
        val uri = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(raw)) raw else "https://$raw"
        return NdefRecord.createUri(uri)
    }

    private fun textRecord(text: String, lang: String = "pt"): NdefRecord {
        val langBytes = lang.toByteArray(Charsets.US_ASCII)
        val textBytes = text.toByteArray(Charset.forName("UTF-8"))
        val payload = ByteArray(1 + langBytes.size + textBytes.size)
        payload[0] = langBytes.size.toByte() // bit 7 = 0 -> UTF-8
        System.arraycopy(langBytes, 0, payload, 1, langBytes.size)
        System.arraycopy(textBytes, 0, payload, 1 + langBytes.size, textBytes.size)
        return NdefRecord(NdefRecord.TNF_WELL_KNOWN, NdefRecord.RTD_TEXT, ByteArray(0), payload)
    }

    private fun emptyMessage(): NdefMessage =
        NdefMessage(arrayOf(NdefRecord(NdefRecord.TNF_EMPTY, null, null, null)))

    private fun writeMessage(tag: Tag, message: NdefMessage, okText: String): String {
        val size = message.toByteArray().size
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            try {
                ndef.connect()
                if (!ndef.isWritable) return "ERRO: a tag está bloqueada (somente leitura)."
                if (ndef.maxSize < size) {
                    return "ERRO: mensagem de $size bytes não cabe na tag (máximo ${ndef.maxSize} bytes)."
                }
                ndef.writeNdefMessage(message)
            } finally {
                try { ndef.close() } catch (_: Exception) {}
            }
            return "$okText\nTamanho gravado: $size bytes."
        }
        val fmt = NdefFormatable.get(tag) ?: return "ERRO: esta tag não suporta NDEF."
        try {
            fmt.connect()
            fmt.format(message)
        } finally {
            try { fmt.close() } catch (_: Exception) {}
        }
        return "$okText\n(tag formatada para NDEF) Tamanho gravado: $size bytes."
    }

    // ---------------------------------------------------------------- Bloqueio (NfcA raw)

    private enum class NtagType(val label: String, val userBytes: Int, val dynLockPage: Int, val cfgPage: Int) {
        NTAG213("NTAG213", 144, 0x28, 0x29),
        NTAG215("NTAG215", 504, 0x82, 0x83),
        NTAG216("NTAG216", 888, 0xE2, 0xE3),
    }

    /** Envia GET_VERSION (0x60) e identifica NTAG213/215/216. */
    private fun detectNtag(nfcA: NfcA): NtagType? {
        val v = try { nfcA.transceive(byteArrayOf(0x60)) } catch (_: Exception) { return null }
        if (v.size < 8 || v[1] != 0x04.toByte() || v[2] != 0x04.toByte()) return null
        return when (v[6].toInt() and 0xFF) {
            0x0F -> NtagType.NTAG213
            0x11 -> NtagType.NTAG215
            0x13 -> NtagType.NTAG216
            else -> null
        }
    }

    private fun readPage(nfcA: NfcA, page: Int): ByteArray {
        val r = nfcA.transceive(byteArrayOf(0x30, page.toByte()))
        if (r.size < 4) throw IllegalStateException("resposta inválida ao ler página $page")
        return r.copyOfRange(0, 4)
    }

    private fun writePage(nfcA: NfcA, page: Int, data: ByteArray) {
        require(data.size == 4)
        nfcA.transceive(byteArrayOf(0xA2.toByte(), page.toByte()) + data)
    }

    private fun readLockState(nfcA: NfcA, type: NtagType?): String {
        val st = readPage(nfcA, 2)
        var s = "estáticos=${hex(st.copyOfRange(2, 4), " ")}"
        if (type != null) {
            val dyn = readPage(nfcA, type.dynLockPage)
            s += ", dinâmicos=${hex(dyn.copyOfRange(0, 3), " ")}"
        }
        return s
    }

    // ---------------------------------------------------------------- Pix (BR Code estático)

    private fun noAccents(s: String): String =
        java.text.Normalizer.normalize(s.trim(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .uppercase()
            .filter { it.code in 0x20..0x7E }

    /** Campo EMV: ID (2) + tamanho (2 dígitos) + valor. */
    private fun emv(id: String, value: String): String {
        require(value.length <= 99) { "campo $id excede 99 caracteres" }
        return id + "%02d".format(value.length) + value
    }

    /** CRC16/CCITT-FALSE: poli 0x1021, init 0xFFFF, sem reflexão, sem XOR final. */
    private fun crc16(s: String): String {
        var crc = 0xFFFF
        for (b in s.toByteArray(Charsets.US_ASCII)) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                crc = crc and 0xFFFF
            }
        }
        return "%04X".format(crc)
    }

    private fun buildPixPayload(rawKey: String, rawName: String, rawCity: String): String {
        val key = rawKey.trim()
        val name = noAccents(rawName).take(25)
        val city = noAccents(rawCity).take(15)
        require(key.isNotEmpty()) { "informe a chave Pix." }
        require(key.length <= 77) { "chave Pix longa demais (máx. 77 caracteres)." }
        require(key.all { it.code in 0x21..0x7E }) { "a chave Pix tem caracteres inválidos (sem espaços/acentos)." }
        require(name.isNotEmpty()) { "informe o nome do recebedor." }
        require(city.isNotEmpty()) { "informe a cidade." }

        val body = emv("00", "01") +
            emv("26", emv("00", "br.gov.bcb.pix") + emv("01", key)) +
            emv("52", "0000") +
            emv("53", "986") +
            emv("58", "BR") +
            emv("59", name) +
            emv("60", city) +
            emv("62", emv("05", "***")) +
            "6304"
        return body + crc16(body)
    }

    // ---------------------------------------------------------------- Copiar

    private fun copyTag(tag: Tag, step: Int, stored: NdefMessage?, storedUid: String?): String {
        val uid = hex(tag.id, ":")
        if (step == 1) {
            val ndef = Ndef.get(tag) ?: return "ERRO: a tag de origem não tem NDEF. Aproxime outra tag de origem."
            val msg = try {
                ndef.connect(); ndef.ndefMessage
            } finally { try { ndef.close() } catch (_: Exception) {} }
            val recs = msg?.records.orEmpty()
            if (msg == null || recs.isEmpty() || (recs.size == 1 && recs[0].tnf == NdefRecord.TNF_EMPTY)) {
                return "ERRO: a tag de origem está vazia. Aproxime outra tag de origem."
            }
            copySource = msg
            copySourceUid = uid
            copyStep = 2
            return "Passo 1/2 OK: origem $uid lida (${recs.size} registro(s), ${msg.toByteArray().size} bytes).\n" +
                recs.joinToString("\n") { "  - " + describe(it) } +
                "\n\nPasso 2/2: aproxime a tag de DESTINO..."
        }
        if (stored == null) { copyStep = 0; return "ERRO: nenhum conteúdo armazenado. Toque em Iniciar cópia." }
        if (uid == storedUid) return "Esta é a tag de origem ($uid). Aproxime a tag de DESTINO..."
        val r = writeMessage(tag, stored, "Passo 2/2 OK: conteúdo copiado para o destino $uid.")
        if (r.startsWith("Passo 2/2 OK")) {
            copyStep = 0
            copySource = null
            copySourceUid = null
            runOnUiThread { btnCopyStart.text = "Iniciar cópia" }
            return r
        }
        return r + "\nTente novamente com a tag de destino (ou outra)."
    }

    // ---------------------------------------------------------------- Memória

    private fun readMemory(tag: Tag): String {
        val nfcA = NfcA.get(tag) ?: return "ERRO: esta tag não suporta NfcA."
        val sb = StringBuilder("UID: ${hex(tag.id, ":")}\n\n")
        try {
            nfcA.connect()
            var firstPage: ByteArray? = null
            var page = 0
            while (page <= 0x27) {
                val r = try { nfcA.transceive(byteArrayOf(0x30, page.toByte())) } catch (e: Exception) {
                    sb.append("(a tag parou de responder na página %02X)\n".format(page)); break
                }
                if (r.size < 16) { sb.append("(resposta curta na página %02X)\n".format(page)); break }
                if (page == 0) firstPage = r.copyOfRange(0, 4)
                else if (page >= 4 && firstPage != null && r.copyOfRange(0, 4).contentEquals(firstPage)) {
                    sb.append("(fim da memória: leitura voltou à página 00)\n"); break
                }
                for (i in 0 until 4) {
                    if (page + i > 0x27) break
                    sb.append("Pág %02X: %s\n".format(page + i, hex(r.copyOfRange(i * 4, i * 4 + 4), " ")))
                }
                page += 4
            }
        } finally {
            try { nfcA.close() } catch (_: Exception) {}
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------- Senha (PWD_AUTH)

    private fun hexToBytes(h: String) =
        ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun passwordTag(tag: Tag, set: Boolean, pwdHex: String, packHex: String): String {
        val nfcA = NfcA.get(tag) ?: return "ERRO: esta tag não suporta NfcA."
        try {
            nfcA.connect()
            val type = detectNtag(nfcA)
                ?: return "ERRO: tag não suportada. Senha só funciona com NTAG213/215/216 originais."
            val pwdPage = type.cfgPage + 2
            val packPage = type.cfgPage + 3
            val pwd = hexToBytes(pwdHex)

            if (!set) {
                // Autentica com a senha atual; se falhar, reconecta (a tag pode estar sem proteção).
                val auth = try { nfcA.transceive(byteArrayOf(0x1B) + pwd) } catch (_: Exception) { null }
                if (auth == null) { try { nfcA.close() } catch (_: Exception) {}; nfcA.connect() }
                // 1) desliga a proteção (AUTH0 = 0xFF), 2) restaura PWD/PACK padrão
                val cfg = readPage(nfcA, type.cfgPage)
                writePage(nfcA, type.cfgPage, byteArrayOf(cfg[0], cfg[1], cfg[2], 0xFF.toByte()))
                writePage(nfcA, pwdPage, byteArrayOf(-1, -1, -1, -1))
                writePage(nfcA, packPage, byteArrayOf(0, 0, 0, 0))
                val cfg2 = readPage(nfcA, type.cfgPage)
                return if (cfg2[3] == 0xFF.toByte()) {
                    "Senha REMOVIDA (${type.label}). PWD = FF FF FF FF, PACK = 00 00, proteção desligada.\n" +
                        "Autenticação com a senha informada: " +
                        (if (auth != null) "OK" else "sem resposta (tag talvez já sem proteção)")
                } else {
                    "ERRO: não foi possível remover. Senha atual incorreta? (AUTH0 = %02X)"
                        .format(cfg2[3].toInt() and 0xFF)
                }
            }

            val pack = hexToBytes(packHex)
            // PWD e PACK primeiro; AUTH0 por último, para a proteção só valer com a senha já gravada.
            writePage(nfcA, pwdPage, pwd)
            writePage(nfcA, packPage, byteArrayOf(pack[0], pack[1], 0, 0))
            val cfg = readPage(nfcA, type.cfgPage)
            writePage(nfcA, type.cfgPage, byteArrayOf(cfg[0], cfg[1], cfg[2], 0x04)) // protege gravação da pág. 4 em diante
            val cfg2 = readPage(nfcA, type.cfgPage)
            return if (cfg2[3] == 0x04.toByte()) {
                "Senha DEFINIDA (${type.label}).\nSenha: ${pwdHex.uppercase()}  PACK: ${packHex.uppercase()}\n" +
                    "Gravação protegida a partir da página 4 (leitura continua livre).\nGuarde a senha."
            } else {
                "ATENÇÃO: PWD/PACK enviados, mas AUTH0 ficou %02X (esperado 04). Confira na aba Memória."
                    .format(cfg2[3].toInt() and 0xFF)
            }
        } finally {
            try { nfcA.close() } catch (_: Exception) {}
        }
    }

    private fun lockTag(tag: Tag): String {
        val nfcA = NfcA.get(tag) ?: return "ERRO: esta tag não suporta NfcA."
        try {
            nfcA.connect()
            // Método A: identifica por GET_VERSION (NTAG213/215/216)
            val type = detectNtag(nfcA)
            if (type != null) return lockNtag(nfcA, type)

            // GET_VERSION falhou ou modelo desconhecido: a tag pode ter parado de responder,
            // então reconecta antes de tentar o método B.
            try { nfcA.close() } catch (_: Exception) {}
            nfcA.connect()
            return lockGenericType2(nfcA)
        } finally {
            try { nfcA.close() } catch (_: Exception) {}
        }
    }

    /** Método A: lock bytes dinâmicos + estáticos conforme o modelo NTAG identificado. */
    private fun lockNtag(nfcA: NfcA, type: NtagType): String {
        // 1) Lock bytes dinâmicos (bloqueiam as páginas acima da 15). Byte 3 é RFUI: preservado.
        val dyn = readPage(nfcA, type.dynLockPage)
        writePage(nfcA, type.dynLockPage, byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), dyn[3]))

        // 2) Lock bytes estáticos (página 2, bytes 2 e 3): bloqueiam páginas 3-15 e os próprios bits de lock.
        val st = readPage(nfcA, 2)
        writePage(nfcA, 2, byteArrayOf(st[0], st[1], 0xFF.toByte(), 0xFF.toByte()))

        // 3) Verificação
        val st2 = readPage(nfcA, 2)
        val dyn2 = readPage(nfcA, type.dynLockPage)
        val ok = st2[2] == 0xFF.toByte() && st2[3] == 0xFF.toByte() &&
            dyn2[0] == 0xFF.toByte() && dyn2[1] == 0xFF.toByte() && dyn2[2] == 0xFF.toByte()
        val metodo = "Método usado: A — GET_VERSION (${type.label}), lock bytes estáticos + dinâmicos."
        return if (ok) {
            "Tag ${type.label} BLOQUEADA com sucesso. Agora é somente leitura (permanente).\n$metodo\n" +
                "Lock bytes: ${readLockState(nfcA, type)}"
        } else {
            "ATENÇÃO: bloqueio enviado, mas a verificação falhou.\n$metodo\n" +
                "Lock bytes: ${readLockState(nfcA, type)}\nUse a aba Ler para conferir."
        }
    }

    /**
     * Método B: bloqueio genérico NFC Forum Type 2 (Ultralight/NTAG), só lock bytes estáticos.
     * WRITE (0xA2) na página 2 com [b0, b1, 0xFF, 0xFF]; b0/b1 são lidos da tag e preservados
     * (são bytes internos/BCC, não devem ser sobrescritos).
     */
    private fun lockGenericType2(nfcA: NfcA): String {
        val metodo = "Método usado: B — genérico Type 2 (GET_VERSION falhou/modelo desconhecido), " +
            "apenas lock bytes estáticos (página 2)."
        val st = try { readPage(nfcA, 2) } catch (e: Exception) {
            return "ERRO: tag não respondeu à leitura da página 2 (${e.message ?: e.javaClass.simpleName}). " +
                "Pode não ser uma tag Type 2.\n$metodo"
        }
        writePage(nfcA, 2, byteArrayOf(st[0], st[1], 0xFF.toByte(), 0xFF.toByte()))
        val st2 = readPage(nfcA, 2)
        val ok = st2[2] == 0xFF.toByte() && st2[3] == 0xFF.toByte()
        return if (ok) {
            "Lock bytes estáticos gravados (bloqueio permanente).\n$metodo\n" +
                "Lock bytes: ${hex(st2.copyOfRange(2, 4), " ")}\n" +
                "AVISO: este método bloqueia só as páginas 3–15. Em tags maiores que 48 bytes " +
                "(ex.: NTAG213/215/216) o restante da memória pode continuar gravável. " +
                "Confira na aba Ler."
        } else {
            "ATENÇÃO: comando enviado, mas a verificação falhou (lock bytes: ${hex(st2.copyOfRange(2, 4), " ")}).\n" +
                "$metodo\nA tag pode ser um clone que ignora o comando. Use a aba Ler para conferir."
        }
    }

    private fun hex(b: ByteArray, sep: String) =
        b.joinToString(sep) { "%02X".format(it.toInt() and 0xFF) }
}

package cz.solum.labelstudio

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.NfcF
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ScrollView
import android.widget.TextView
import android.widget.ArrayAdapter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

data class EditorCard(
    val title: String,
    val main: String,
    val note: String,
    val theme: Int,
    val icon: Int,
    val size: Int,
    val align: Int,
)

enum class PanelProfile(
    val id: String,
    val title: String,
    val width: Int,
    val height: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val chunkHeaderSize: Int,
    val maxChunkData: Int,
    val usesBigBitmapProtocol: Boolean,
) {
    SMALL("small", "Small 360x184", 360, 184, 184, 360, 2, 72, false),
    BIG("big", "Big 480x800", 480, 800, 800, 480, 4, 76, true);

    val packedLen: Int
        get() = width * height / 4

    companion object {
        fun fromId(id: String?): PanelProfile = entries.firstOrNull { it.id == id } ?: SMALL
    }
}

class MainActivity : Activity() {
    private val imageRequestCode = 42
    private val cameraRequestCode = 43
    private val adapter: BluetoothAdapter by lazy {
        (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    }
    private val nfcAdapter: NfcAdapter? by lazy { NfcAdapter.getDefaultAdapter(this) }
    private val devices = linkedMapOf<String, BluetoothDevice>()
    private var selectedDevice: BluetoothDevice? = null
    private var packedBitmap: ByteArray? = null
    private var previewBitmap: Bitmap? = null
    private var currentProfile: PanelProfile = PanelProfile.SMALL

    private lateinit var deviceList: LinearLayout
    private lateinit var selectedText: TextView
    private lateinit var logText: TextView
    private lateinit var preview: ImageView
    private lateinit var labelCanvas: LabelCanvasView
    private lateinit var statusText: TextView
    private lateinit var scanPage: LinearLayout
    private lateinit var editorPage: LinearLayout
    private lateinit var editorText: EditText
    private lateinit var editorTitle: EditText
    private lateinit var editorNote: EditText
    private lateinit var themeSpinner: Spinner
    private lateinit var iconSpinner: Spinner
    private lateinit var sizeSpinner: Spinner
    private lateinit var alignSpinner: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Solum.activeProfile = currentProfile
        buildUi()
        requestBlePermissions()
        log("Aplikace pripravena.")
    }

    override fun onResume() {
        super.onResume()
        // The public image uploader must not run the experimental NFC memory writes.
    }

    override fun onPause() {
        nfcAdapter?.disableReaderMode(this)
        super.onPause()
    }

    private fun buildUi() {
        val screenWidth = resources.displayMetrics.widthPixels
        val canvasHeight = ((screenWidth - 24) * Solum.BITMAP_HEIGHT.toFloat() / Solum.BITMAP_WIDTH).toInt().coerceIn(360, 620)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 10, 10, 8)
            setBackgroundColor(Color.rgb(239, 245, 247))
        }

        val title = TextView(this).apply {
            text = "SOLUM Studio"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 46, 54))
        }
        root.addView(title)

        statusText = TextView(this).apply {
            text = "Naskenuj stitky, vyber kartu a klepni na nahled pro editaci."
            textSize = 12f
            setTextColor(Color.rgb(70, 93, 102))
            setPadding(0, 2, 0, 4)
        }
        root.addView(statusText)

        logText = TextView(this).apply {
            textSize = 12f
            setTextColor(0xffdde7f0.toInt())
            setBackgroundColor(0xff0d1117.toInt())
            setPadding(12, 12, 12, 12)
        }

        scanPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scanPage.addView(TextView(this).apply {
            text = "Moje stitky"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 46, 54))
            setPadding(0, 10, 0, 2)
        })
        scanPage.addView(TextView(this).apply {
            text = "Nahled otevira editor. Karta jen vybere stitek pro Info nebo odeslani."
            textSize = 12f
            setTextColor(Color.rgb(88, 111, 119))
            setPadding(0, 0, 0, 8)
        })
        val scanToolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 10, 0, 8)
        }
        scanToolbar.addView(toolButton("Scan") { scan() })
        scanToolbar.addView(toolButton("Panel") { choosePanelProfile() })
        scanToolbar.addView(toolButton("Info") { infoSelected() })
        scanToolbar.addView(toolButton("NFC test") { showNfcHelp() })
        scanToolbar.addView(toolButton("Log") { showLogDialog() })
        scanPage.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(scanToolbar)
        })
        selectedText = TextView(this).apply {
            text = "Vybrano: nic / profil ${currentProfile.title}"
            setTextColor(Color.rgb(29, 78, 86))
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(Color.rgb(222, 244, 241), Color.rgb(159, 216, 209), 20f)
            setPadding(12, 9, 12, 9)
        }
        scanPage.addView(selectedText)
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scanPage.addView(ScrollView(this).apply { addView(deviceList) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(scanPage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        editorPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val editorToolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4, 0, 8)
        }
        editorToolbar.addView(toolButton("Zpet") { showScanPage() })
        editorToolbar.addView(toolButton("Panel") { choosePanelProfile() })
        editorToolbar.addView(toolButton("Odeslat") { sendEditorText() })
        editorToolbar.addView(toolButton("Prazdne platno") { clearCanvas() })
        editorToolbar.addView(toolButton("Log") { showLogDialog() })
        editorPage.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(editorToolbar)
        })
        labelCanvas = LabelCanvasView(this).apply {
            setOnChange { syncCanvasPreview() }
            setOnEditRequest { editSelectedCanvasItem() }
            setOnMenuRequest { showSelectedItemMenu() }
        }
        editorPage.addView(labelCanvas, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, canvasHeight))
        editorPage.addView(buildEditorPanel(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        /*
        editorTitle = EditText(this).apply {
            hint = "Nadpis"
            setSingleLine(true)
            setText("SOLUM")
        }
        editorText = EditText(this).apply {
            hint = "Hlavni text"
            setSingleLine(false)
            minLines = 2
            setText("Pizza Daniel")
        }
        editorNote = EditText(this).apply {
            hint = "Poznamka / spodni radek"
            setSingleLine(true)
            setText("450 C+")
        }
        themeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Bile pozadi", "Zlute pozadi", "Cervene pozadi", "Cernej ramecek", "Pizza karta", "Minimal")
            )
        }
        iconSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Bez ikony", "Kruh", "Hvezda", "Srdce", "Pizza", "Varovani")
            )
        }
        sizeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Normal", "Velke", "Obri")
            )
            setSelection(1)
        }
        alignSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Na stred", "Vlevo", "Vpravo")
            )
        }
        editor.addView(editorTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        editor.addView(editorText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        editor.addView(editorNote, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val editorOptions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        editorOptions.addView(themeSpinner, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        editorOptions.addView(iconSpinner, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        editorOptions.addView(sizeSpinner, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        editorOptions.addView(alignSpinner, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        editor.addView(editorOptions, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        body.addView(editor)
        */
        preview = ImageView(this).apply {
            setBackgroundColor(0xffeef1f4.toInt())
            adjustViewBounds = true
        }
        preview.visibility = View.GONE
        editorPage.addView(preview, LinearLayout.LayoutParams(1, 1))
        root.addView(editorPage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        syncCanvasPreview()
    }

    private fun button(text: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(31, 111, 235))
            minHeight = 0
            minimumHeight = 0
            setPadding(4, 4, 4, 4)
            setOnClickListener { onClick() }
        }
    }

    private fun toolButton(text: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 46, 54))
            background = roundedBg(Color.rgb(229, 246, 242), Color.rgb(151, 213, 201), 18f)
            minWidth = 118
            minHeight = 0
            minimumHeight = 0
            setPadding(18, 12, 18, 12)
            setOnClickListener { onClick() }
        }
    }

    private fun showScanPage() {
        scanPage.visibility = View.VISIBLE
        editorPage.visibility = View.GONE
        statusText.text = "Vyber stitek, nastav profil panelu a potom otevri editor."
    }

    private fun showEditorPage() {
        scanPage.visibility = View.GONE
        editorPage.visibility = View.VISIBLE
        statusText.text = "Editor: klepni na objekt, tahem posun, dvema prsty velikost a otoceni."
    }

    private fun showLogDialog() {
        val logView = TextView(this).apply {
            text = logText.text
            textSize = 12f
            setTextColor(0xffdde7f0.toInt())
            setBackgroundColor(0xff0d1117.toInt())
            setPadding(12, 12, 12, 12)
        }
        AlertDialog.Builder(this)
            .setTitle("Log")
            .setView(ScrollView(this).apply { addView(logView) })
            .setPositiveButton("Zavrit", null)
            .show()
    }

    private fun showNfcHelp() {
        log("NFC test je v teto verejne verzi vypnuty. NFC probuzeni FW neni overene.")
    }

    private fun enableNfcReader() {
        val adapter = nfcAdapter ?: return
        if (!adapter.isEnabled) return
        adapter.enableReaderMode(
            this,
            { tag -> handleNfcTag(tag) },
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
            null
        )
    }

    private fun handleNfcTag(tag: Tag) {
        val out = StringBuilder()
        out.appendLine("NFC tag id=${tag.id.toHex()} tech=${tag.techList.joinToString()}")

        val nfcf = NfcF.get(tag)
        if (nfcf == null) {
            out.appendLine("NFC-F/FeliCa neni dostupne pro raw transceive.")
            runOnUiThread { log(out.toString().trim()) }
            return
        }

        try {
            nfcf.connect()
            nfcf.timeout = 1000
            out.appendLine("NFC-F connected max=${nfcf.maxTransceiveLength} timeout=${nfcf.timeout}ms")
            val polling = nfcf.transceive(byteArrayOf(0x06, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0x01, 0x00))
            out.appendLine("POLL FF FF -> ${polling.toHex()}")
            val idm = if (polling.size >= 10 && polling[1] == 0x01.toByte()) polling.copyOfRange(2, 10) else null
            if (idm != null) {
                out.appendLine("IDm=${idm.toHex()}")
                val reqSystemCode = byteArrayOf(
                    0x0A, 0x0C,
                    idm[0], idm[1], idm[2], idm[3], idm[4], idm[5], idm[6], idm[7]
                )
                out.appendLine("REQ_SYSTEM_CODE -> ${nfcf.transceive(reqSystemCode).toHex()}")
                transceiveNfcF(out, nfcf, "REQ_RESPONSE", byteArrayOf(
                    0x0A, 0x04,
                    idm[0], idm[1], idm[2], idm[3], idm[4], idm[5], idm[6], idm[7]
                ))
                transceiveNfcF(out, nfcf, "REQ_SERVICE 000B", byteArrayOf(
                    0x0C, 0x02,
                    idm[0], idm[1], idm[2], idm[3], idm[4], idm[5], idm[6], idm[7],
                    0x01, 0x0B, 0x00
                ))
                transceiveNfcF(out, nfcf, "REQ_SERVICE 0009", byteArrayOf(
                    0x0C, 0x02,
                    idm[0], idm[1], idm[2], idm[3], idm[4], idm[5], idm[6], idm[7],
                    0x01, 0x09, 0x00
                ))
                transceiveNfcF(out, nfcf, "READ 000B blk0", byteArrayOf(
                    0x10, 0x06,
                    idm[0], idm[1], idm[2], idm[3], idm[4], idm[5], idm[6], idm[7],
                    0x01, 0x0B, 0x00,
                    0x01, 0x80.toByte(), 0x00
                ))
                transceiveNfcF(out, nfcf, "READ 0009 blk0", byteArrayOf(
                    0x10, 0x06,
                    idm[0], idm[1], idm[2], idm[3], idm[4], idm[5], idm[6], idm[7],
                    0x01, 0x09, 0x00,
                    0x01, 0x80.toByte(), 0x00
                ))
                for (block in 1..7) {
                    transceiveNfcF(out, nfcf, "READ 000B blk$block", readWithoutEncryption(idm, 0x000B, block))
                }
                for (block in 1..7) {
                    transceiveNfcF(out, nfcf, "READ 0009 blk$block", readWithoutEncryption(idm, 0x0009, block))
                }
                transceiveNfcF(out, nfcf, "WRITE 0009 blk1 zeros", writeWithoutEncryption(
                    idm,
                    0x0009,
                    1,
                    ByteArray(16) { 0x00 }
                ))
                transceiveNfcF(out, nfcf, "READ 0009 blk1 after write", readWithoutEncryption(idm, 0x0009, 1))
                writeNdefUrl(out, nfcf, idm, "solum.local/wake")
                transceiveNfcF(out, nfcf, "READ 0009 attr after NDEF", readWithoutEncryption(idm, 0x0009, 0))
                transceiveNfcF(out, nfcf, "READ 0009 blk1 after NDEF", readWithoutEncryption(idm, 0x0009, 1))
                transceiveNfcF(out, nfcf, "READ 0009 blk2 after NDEF", readWithoutEncryption(idm, 0x0009, 2))
            }
        } catch (ex: Throwable) {
            out.appendLine("NFC chyba: ${ex.javaClass.simpleName}: ${ex.message}")
        } finally {
            try {
                nfcf.close()
            } catch (_: Throwable) {
            }
        }
        runOnUiThread { log(out.toString().trim()) }
    }

    private fun transceiveNfcF(out: StringBuilder, nfcf: NfcF, label: String, command: ByteArray) {
        try {
            out.appendLine("$label -> ${nfcf.transceive(command).toHex()}")
        } catch (ex: Throwable) {
            out.appendLine("$label chyba: ${ex.javaClass.simpleName}: ${ex.message}")
        }
    }

    private fun readWithoutEncryption(idm: ByteArray, serviceCode: Int, block: Int): ByteArray {
        return byteArrayOf(
            0x10, 0x06,
            idm[0], idm[1], idm[2], idm[3], idm[4], idm[5], idm[6], idm[7],
            0x01, (serviceCode and 0xFF).toByte(), ((serviceCode ushr 8) and 0xFF).toByte(),
            0x01, 0x80.toByte(), (block and 0xFF).toByte()
        )
    }

    private fun writeWithoutEncryption(idm: ByteArray, serviceCode: Int, block: Int, data: ByteArray): ByteArray {
        require(data.size == 16) { "FeliCa block must be 16 B" }
        return byteArrayOf(
            0x20, 0x08,
            idm[0], idm[1], idm[2], idm[3], idm[4], idm[5], idm[6], idm[7],
            0x01, (serviceCode and 0xFF).toByte(), ((serviceCode ushr 8) and 0xFF).toByte(),
            0x01, 0x80.toByte(), (block and 0xFF).toByte()
        ) + data
    }

    private fun writeNdefUrl(out: StringBuilder, nfcf: NfcF, idm: ByteArray, urlWithoutHttps: String) {
        val payload = byteArrayOf(0x04) + urlWithoutHttps.encodeToByteArray()
        require(payload.size <= 255) { "URI payload is too long for this simple NDEF writer" }
        val ndef = byteArrayOf(
            0xD1.toByte(),
            0x01,
            payload.size.toByte(),
            0x55
        ) + payload
        val block1 = ByteArray(16)
        val block2 = ByteArray(16)
        ndef.copyInto(block1, 0, 0, minOf(16, ndef.size))
        if (ndef.size > 16) {
            ndef.copyInto(block2, 0, 16, ndef.size)
        }
        transceiveNfcF(out, nfcf, "WRITE NDEF blk1 https://$urlWithoutHttps", writeWithoutEncryption(idm, 0x0009, 1, block1))
        transceiveNfcF(out, nfcf, "WRITE NDEF blk2 pad", writeWithoutEncryption(idm, 0x0009, 2, block2))

        val attr = byteArrayOf(
            0x10, 0x02, 0x01, 0x00, 0x3C, 0x00, 0x00,
            ((ndef.size ushr 16) and 0xFF).toByte(),
            ((ndef.size ushr 8) and 0xFF).toByte(),
            (ndef.size and 0xFF).toByte(),
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00
        )
        val checksum = attr.take(14).sumOf { it.toInt() and 0xFF }
        attr[14] = ((checksum ushr 8) and 0xFF).toByte()
        attr[15] = (checksum and 0xFF).toByte()
        transceiveNfcF(out, nfcf, "WRITE NDEF attr len=${ndef.size}", writeWithoutEncryption(idm, 0x0009, 0, attr))
    }

    private fun buildEditorPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 10, 10, 10)
            background = roundedBg(Color.rgb(255, 255, 255), Color.rgb(184, 211, 218), 20f)
        }
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 0)
        }
        fun openSection(title: String, content: LinearLayout) {
            detail.removeAllViews()
            detail.addView(TextView(this).apply {
                text = title
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(55, 65, 81))
                setPadding(4, 0, 0, 4)
            })
            detail.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        tabs.addView(navButton("A", "Text") { openSection("Text a pismo", textTools()) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabs.addView(navButton("+", "Vlozit") { openSection("Vlozit do stitku", insertTools()) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabs.addView(navButton("#", "Styl") { openSection("Barvy a ramecky", styleTools()) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabs.addView(navButton("[]", "Vrstva") { openSection("Pozice a vrstvy", arrangeTools()) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(tabs, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        panel.addView(detail, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        openSection("Text a pismo", textTools())
        return panel
    }

    private fun navButton(icon: String, label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = "$icon\n$label"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 46, 54))
            gravity = Gravity.CENTER
            background = roundedBg(Color.rgb(232, 247, 244), Color.rgb(164, 216, 207), 18f)
            minHeight = 72
            setPadding(8, 12, 8, 12)
            setOnClickListener { onClick() }
        }
    }

    private fun propButton(text: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 46, 54))
            background = roundedBg(Color.rgb(247, 241, 220), Color.rgb(229, 205, 129), 16f)
            minWidth = 126
            minHeight = 0
            minimumHeight = 0
            setPadding(14, 10, 14, 10)
            setOnClickListener { onClick() }
        }
    }

    private fun textTools(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(panelRow(
                propButton("Pridat text") { addCanvasText() },
                propButton("Upravit text") { editSelectedCanvasItem() },
                propButton("Smazat vybrane") { deleteSelectedObject() },
            ))
            addView(panelCaption("Font"))
            addView(panelRow(
                choiceButton("Bezpatkove") { labelCanvas.setSelectedFont(0); syncCanvasPreview() },
                choiceButton("Patkove") { labelCanvas.setSelectedFont(1); syncCanvasPreview() },
                choiceButton("Mono") { labelCanvas.setSelectedFont(2); syncCanvasPreview() },
            ))
            addView(panelCaption("Styl a velikost"))
            addView(panelRow(
                choiceButton("Normal") { labelCanvas.setSelectedItalic(false); syncCanvasPreview() },
                choiceButton("Kurziva") { labelCanvas.setSelectedItalic(true); syncCanvasPreview() },
                choiceButton("A-") { labelCanvas.resizeSelected(0.89f); syncCanvasPreview() },
                choiceButton("A+") { labelCanvas.resizeSelected(1.12f); syncCanvasPreview() },
            ))
            addView(panelCaption("Barva textu"))
            addView(panelRow(
                colorButton("Cerna", Color.rgb(16, 16, 16)) { labelCanvas.setSelectedColor(0); syncCanvasPreview() },
                colorButton("Cervena", Color.rgb(178, 34, 34)) { labelCanvas.setSelectedColor(1); syncCanvasPreview() },
                colorButton("Zluta", Color.rgb(224, 177, 0)) { labelCanvas.setSelectedColor(2); syncCanvasPreview() },
                colorButton("Bila", Color.WHITE) { labelCanvas.setSelectedColor(3); syncCanvasPreview() },
            ))
        }
    }

    private fun insertTools(): LinearLayout {
        return toolRow(
            propButton("Obrazek") { pickImage() },
            propButton("Fotka") { takePhoto() },
            propButton("Ikona") { chooseSymbol("Vyber ikonu", listOf("*", "!", "P", "<3", "OK", "%")) },
            propButton("Smajlik") { chooseSymbol("Vyber smajlik", listOf(":)", ":-)", ";)", ":D", ":P", ":(")) },
            propButton("Symbol") { chooseSymbol("Vyber symbol", listOf("<3", "+", "-", "x", "#", "@", "50%", "SALE")) },
            propButton("Vlastni") { addCustomSymbol() },
        )
    }

    private fun chooseSymbol(title: String, symbols: List<String>) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(symbols.toTypedArray()) { _, which ->
                labelCanvas.addSymbol(symbols[which])
                syncCanvasPreview()
            }
            .setNegativeButton("Zrusit", null)
            .show()
    }

    private fun addCustomSymbol() {
        val input = EditText(this).apply {
            hint = "Symbol nebo kratky text"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Vlastni symbol")
            .setView(input)
            .setPositiveButton("Vlozit") { _, _ ->
                labelCanvas.addSymbol(input.text.toString().trim().ifBlank { "*" })
                syncCanvasPreview()
            }
            .setNegativeButton("Zrusit", null)
            .show()
    }

    private fun styleTools(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(panelRow(
                propButton("Ramecek") { labelCanvas.nextFrame(); syncCanvasPreview() },
                propButton("Vymazat") { clearCanvas() },
            ))
            addView(panelCaption("Fotka"))
            addView(panelRow(
                choiceButton("Priblizit") { labelCanvas.zoomPhoto(1.12f); syncCanvasPreview() },
                choiceButton("Oddalit") { labelCanvas.zoomPhoto(0.89f); syncCanvasPreview() },
            ))
            addView(panelCaption("Barva vybraneho objektu"))
            addView(panelRow(
                colorButton("Cerna", Color.rgb(16, 16, 16)) { labelCanvas.setSelectedColor(0); syncCanvasPreview() },
                colorButton("Cervena", Color.rgb(178, 34, 34)) { labelCanvas.setSelectedColor(1); syncCanvasPreview() },
                colorButton("Zluta", Color.rgb(224, 177, 0)) { labelCanvas.setSelectedColor(2); syncCanvasPreview() },
                colorButton("Bila", Color.WHITE) { labelCanvas.setSelectedColor(3); syncCanvasPreview() },
            ))
        }
    }

    private fun arrangeTools(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(panelRow(
                propButton("Otoc -") { labelCanvas.rotateSelected(-8f); syncCanvasPreview() },
                propButton("Otoc +") { labelCanvas.rotateSelected(8f); syncCanvasPreview() },
            ))
            addView(panelRow(
                propButton("Dopredu") { labelCanvas.bringSelectedForward(); syncCanvasPreview() },
                propButton("Dozadu") { labelCanvas.sendSelectedBackward(); syncCanvasPreview() },
                propButton("Smazat vybrane") { deleteSelectedObject() },
            ))
        }
    }

    private fun deleteSelectedObject() {
        if (!labelCanvas.hasSelection()) {
            log("Nejdriv klepni na objekt, ktery chces smazat.")
            return
        }
        labelCanvas.deleteSelected()
        syncCanvasPreview()
        log("Vybrany objekt smazan.")
    }

    private fun clearCanvas() {
        labelCanvas.clearCanvas()
        syncCanvasPreview()
        log("Platno vymazano, muzes zacit znovu.")
    }

    private fun toolRow(vararg views: View): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            for (view in views) addView(view)
        }
    }

    private fun panelRow(vararg views: View): HorizontalScrollView {
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(toolRow(*views))
        }
    }

    private fun panelCaption(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(88, 111, 119))
            setPadding(4, 10, 0, 4)
        }
    }

    private fun choiceButton(text: String, onClick: () -> Unit): Button {
        return propButton(text, onClick).apply {
            background = roundedBg(Color.rgb(232, 247, 244), Color.rgb(164, 216, 207), 16f)
        }
    }

    private fun colorButton(text: String, color: Int, onClick: () -> Unit): Button {
        return propButton(text, onClick).apply {
            setTextColor(if (color == Color.WHITE) Color.rgb(20, 46, 54) else Color.WHITE)
            background = roundedBg(color, Color.rgb(95, 112, 118), 16f)
        }
    }

    private fun roundedBg(fill: Int, stroke: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius
            setStroke(1, stroke)
        }
    }

    private fun requestBlePermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.CAMERA)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.CAMERA)
        }
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 10)
    }

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, imageRequestCode)
    }

    private fun takePhoto() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 11)
            log("Povolte kameru a zkuste Foto znovu.")
            return
        }
        val intent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
        startActivityForResult(intent, cameraRequestCode)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == imageRequestCode && resultCode == RESULT_OK) {
            data?.data?.let { loadImage(it) }
        }
        if (requestCode == cameraRequestCode && resultCode == RESULT_OK) {
            val bitmap = data?.extras?.get("data") as? Bitmap
            if (bitmap != null) {
                loadBitmapIntoPreview(bitmap, "Fotka pripravena")
            } else {
                log("Foto chyba: kamera nevratila bitmapu.")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun scan() {
        devices.clear()
        deviceList.removeAllViews()
        log("Skenuji BLE...")
        val scanner = adapter.bluetoothLeScanner
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val name = result.scanRecord?.deviceName ?: device.name ?: "<bez jmena>"
                val serviceMatch = result.scanRecord?.serviceUuids?.any { it.uuid == Solum.SERVICE_UUID } == true
                if (!name.startsWith("SOLUM-", true) && !serviceMatch && name == "<bez jmena>") return
                if (devices.containsKey(device.address)) return
                devices[device.address] = device
                runOnUiThread { addDeviceRow(device, name, result.rssi, serviceMatch) }
            }
        }
        scanner.startScan(callback)
        deviceList.postDelayed({
            scanner.stopScan(callback)
            log("Scan hotovy: ${devices.size} zarizeni.")
        }, 6000)
    }

    @SuppressLint("MissingPermission")
    private fun addDeviceRow(device: BluetoothDevice, name: String, rssi: Int, serviceMatch: Boolean) {
        val label = if (name == "<bez jmena>" && serviceMatch) aliasFromAddress(device.address) else name
        val profile = panelProfileForDevice(device)
        val stored = loadStoredPreview(device)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 14)
            background = roundedBg(Color.WHITE, Color.rgb(210, 225, 230), 22f)
            setOnClickListener { selectDevice(device, label) }
        }
        val previewBox = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 46, 54))
            background = roundedBg(Color.rgb(255, 229, 117), Color.rgb(228, 190, 55), 16f)
            setOnClickListener {
                selectDevice(device, label)
                if (stored != null) {
                    loadLastPreview(device)
                } else {
                    clearCanvas()
                    log("Novy navrh pro ${device.address}.")
                }
                showEditorPage()
            }
        }
        if (stored != null) {
            previewBox.text = ""
            val targetW = (resources.displayMetrics.widthPixels - 68).coerceAtLeast(260)
            val targetH = (targetW * profile.height.toFloat() / profile.width).toInt()
            val scaled = Bitmap.createScaledBitmap(stored, targetW, targetH, true)
            previewBox.background = android.graphics.drawable.BitmapDrawable(resources, scaled)
        } else {
            previewBox.text = "Novy navrh\nklepni pro editor"
        }
        val previewHeight = ((resources.displayMetrics.widthPixels - 68) * profile.height.toFloat() / profile.width).toInt().coerceIn(150, 520)
        card.addView(previewBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, previewHeight))

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4, 10, 4, 0)
        }
        info.addView(TextView(this).apply {
            text = label
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 46, 54))
        })
        info.addView(TextView(this).apply {
            text = device.address
            textSize = 12f
            setTextColor(Color.rgb(88, 111, 119))
        })
        info.addView(TextView(this).apply {
            text = "${if (serviceMatch || label.startsWith("SOLUM-")) "SOLUM sluzba" else "Neovereno"}  RSSI $rssi"
            textSize = 12f
            setTextColor(if (serviceMatch || label.startsWith("SOLUM-")) Color.rgb(32, 122, 99) else Color.rgb(142, 94, 34))
        })
        info.addView(TextView(this).apply {
            text = "Panel: ${profile.title}"
            textSize = 12f
            setTextColor(Color.rgb(88, 111, 119))
        })
        card.addView(info, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, 12, 0, 0)
        }
        deviceList.addView(card, lp)
    }

    private fun selectDevice(device: BluetoothDevice, label: String) {
        selectedDevice = device
        applyPanelProfile(panelProfileForDevice(device), persistForSelected = false)
        selectedText.text = "Vybrano: $label / ${device.address} / ${currentProfile.title}"
        log("Vybran stitek $label, panel ${currentProfile.title}.")
    }

    private fun choosePanelProfile() {
        val device = selectedDevice
        if (device == null) {
            log("Nejdriv vyberte stitek, potom nastavte profil panelu.")
            return
        }
        val profiles = listOf(PanelProfile.SMALL, PanelProfile.BIG)
        val labels = profiles.map { it.title }.toTypedArray()
        val currentIndex = profiles.indexOfFirst { it == currentProfile }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Profil panelu")
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                val profile = profiles[which]
                applyPanelProfile(profile, persistForSelected = true)
                selectedText.text = "Vybrano: ${device.name ?: aliasFromAddress(device.address)} / ${device.address} / ${currentProfile.title}"
                dialog.dismiss()
            }
            .setNegativeButton("Zrusit", null)
            .show()
    }

    private fun applyPanelProfile(profile: PanelProfile, persistForSelected: Boolean) {
        currentProfile = profile
        Solum.activeProfile = profile
        updateCanvasLayoutForProfile()
        if (persistForSelected) {
            selectedDevice?.let { savePanelProfile(it.address, profile) }
            syncCanvasPreview()
            log("Panel nastaven na ${profile.title}.")
        }
    }

    private fun updateCanvasLayoutForProfile() {
        if (!::labelCanvas.isInitialized) return
        val screenWidth = resources.displayMetrics.widthPixels
        val canvasHeight = ((screenWidth - 24) * currentProfile.height.toFloat() / currentProfile.width).toInt().coerceIn(280, 760)
        val params = (labelCanvas.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, canvasHeight)
        params.width = LinearLayout.LayoutParams.MATCH_PARENT
        params.height = canvasHeight
        labelCanvas.layoutParams = params
        labelCanvas.requestLayout()
    }

    private fun inspectSelected() {
        val device = requireSelected() ?: return
        runBle("Inspect") {
            SolumClient(this, device).use { client ->
                val report = client.inspect()
                runOnUiThread { log(report) }
            }
        }
    }

    private fun infoSelected() {
        val device = requireSelected() ?: return
        runBle("Info") {
            SolumClient(this, device).use { client ->
                client.connectSolum()
                val info = client.getInfo()
                runOnUiThread { log(info) }
            }
        }
    }

    private fun uploadSelected() {
        val device = requireSelected() ?: return
        val bitmap = packedBitmap
        if (bitmap == null) {
            log("Nejdriv vyberte obrazek.")
            return
        }
        runBle("Upload") {
            SolumClient(this, device, currentProfile).use { client ->
                client.connectSolum()
                client.uploadBitmap(bitmap) { msg -> runOnUiThread { log(msg) } }
                runOnUiThread {
                    saveLastPreview(device)
                    log("Hotovo: bitmapa odeslana.")
                }
            }
        }
    }

    private fun sendEditorText() {
        val device = requireSelected() ?: return
        val packed = prepareEditorBitmap()
        runBle("Text upload") {
            SolumClient(this, device, currentProfile).use { client ->
                client.connectSolum()
                client.uploadBitmap(packed) { msg -> runOnUiThread { log(msg) } }
                runOnUiThread {
                    saveLastPreview(device)
                    log("Hotovo: textova karta odeslana.")
                }
            }
        }
    }

    private fun previewEditorCard() {
        prepareEditorBitmap()
        log("Nahled navrhu pripraven.")
    }

    private fun prepareEditorBitmap(): ByteArray {
        val bitmap = labelCanvas.renderBitmap()
        preview.setImageBitmap(bitmap)
        previewBitmap = bitmap
        val packed = Solum.packBitmap(bitmap)
        packedBitmap = packed
        return packed
    }

    private fun syncCanvasPreview() {
        val bitmap = labelCanvas.renderBitmap()
        preview.setImageBitmap(bitmap)
        previewBitmap = bitmap
        packedBitmap = Solum.packBitmap(bitmap)
    }

    private fun addCanvasText() {
        val input = EditText(this).apply {
            hint = "Text"
            setSingleLine(false)
            minLines = 2
            setText("Text")
        }
        AlertDialog.Builder(this)
            .setTitle("Pridat text")
            .setView(input)
            .setPositiveButton("Pridat") { _, _ ->
                labelCanvas.addText(input.text.toString())
                syncCanvasPreview()
            }
            .setNegativeButton("Zrusit", null)
            .show()
    }

    private fun editSelectedCanvasItem() {
        val current = labelCanvas.selectedText()
        if (current == null) {
            log("Nejdriv vyberte prvek na stitku.")
            return
        }
        val input = EditText(this).apply {
            hint = "Text"
            setSingleLine(false)
            minLines = 2
            setText(current)
        }
        AlertDialog.Builder(this)
            .setTitle("Upravit prvek")
            .setView(input)
            .setPositiveButton("Ulozit") { _, _ ->
                labelCanvas.updateSelectedText(input.text.toString())
                syncCanvasPreview()
            }
            .setNegativeButton("Zrusit", null)
            .show()
    }

    private fun showSelectedItemMenu() {
        if (labelCanvas.selectedText() == null) {
            log("Nejdriv vyberte prvek na stitku.")
            return
        }
        val actions = arrayOf("Upravit text", "Vetsi", "Mensi", "Barva", "Dopredu", "Dozadu", "Smazat")
        AlertDialog.Builder(this)
            .setTitle("Prvek")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> editSelectedCanvasItem()
                    1 -> labelCanvas.resizeSelected(1.12f)
                    2 -> labelCanvas.resizeSelected(0.89f)
                    3 -> labelCanvas.nextColor()
                    4 -> labelCanvas.bringSelectedForward()
                    5 -> labelCanvas.sendSelectedBackward()
                    6 -> labelCanvas.deleteSelected()
                }
                syncCanvasPreview()
            }
            .show()
    }

    private fun requireSelected(): BluetoothDevice? {
        val device = selectedDevice
        if (device == null) log("Nejdriv vyberte stitek.")
        return device
    }

    private fun loadImage(uri: Uri) {
        try {
            val source = contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
            loadBitmapIntoPreview(source, "Obrazek pripraven")
        } catch (ex: Throwable) {
            log("Obrazek chyba: ${ex.message}")
        }
    }

    private fun loadBitmapIntoPreview(source: Bitmap, label: String) {
        labelCanvas.setPhotoSource(source)
        val dithered = labelCanvas.renderBitmap()
        preview.setImageBitmap(dithered)
        previewBitmap = dithered
        packedBitmap = Solum.packBitmap(dithered)
        log("$label preveden pro ${currentProfile.title}: ${packedBitmap!!.size} B.")
    }

    private fun centerCrop(source: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val sourceRatio = source.width.toFloat() / source.height.toFloat()
        val targetRatio = targetW.toFloat() / targetH.toFloat()
        val cropW: Int
        val cropH: Int
        if (sourceRatio > targetRatio) {
            cropH = source.height
            cropW = (cropH * targetRatio).toInt()
        } else {
            cropW = source.width
            cropH = (cropW / targetRatio).toInt()
        }
        val x = ((source.width - cropW) / 2).coerceAtLeast(0)
        val y = ((source.height - cropH) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(source, x, y, cropW.coerceAtMost(source.width), cropH.coerceAtMost(source.height))
        return Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
    }

    private fun log(message: String) {
        Log.d("SolumLabelStudio", message)
        if (::statusText.isInitialized) {
            statusText.text = message.lines().firstOrNull().orEmpty()
        }
        val line = "[${java.time.LocalTime.now().withNano(0)}] $message\n"
        logText.text = line + logText.text
    }

    private fun runBle(title: String, action: () -> Unit) {
        Thread {
            try {
                runOnUiThread { log("$title: start") }
                action()
            } catch (ex: Throwable) {
                runOnUiThread { log("$title chyba: ${ex.javaClass.simpleName}: ${ex.message}") }
            }
        }.start()
    }

    private fun aliasFromAddress(address: String): String {
        return "SOLUM-" + address.replace(":", "").takeLast(4).uppercase()
    }

    private fun panelPrefs() = getSharedPreferences("solum_panel_profiles", Context.MODE_PRIVATE)

    private fun panelProfileForDevice(device: BluetoothDevice): PanelProfile {
        return PanelProfile.fromId(panelPrefs().getString(device.address, PanelProfile.SMALL.id))
    }

    private fun savePanelProfile(address: String, profile: PanelProfile) {
        panelPrefs().edit().putString(address, profile.id).apply()
    }

    private fun previewFile(device: BluetoothDevice): File {
        val dir = File(filesDir, "label_previews")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, device.address.replace(":", "") + "_${panelProfileForDevice(device).id}.png")
    }

    private fun loadStoredPreview(device: BluetoothDevice): Bitmap? {
        val file = previewFile(device)
        if (!file.exists()) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (_: Throwable) {
            null
        }
    }

    private fun saveLastPreview(device: BluetoothDevice) {
        val bitmap = previewBitmap ?: return
        try {
            FileOutputStream(previewFile(device)).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            log("Nahled ulozen pro ${device.address}.")
        } catch (ex: Throwable) {
            log("Ulozeni nahledu selhalo: ${ex.message}")
        }
    }

    private fun loadLastPreview(device: BluetoothDevice) {
        val file = previewFile(device)
        if (!file.exists()) {
            preview.setImageDrawable(null)
            previewBitmap = null
            packedBitmap = null
            log("Pro ${device.address} zatim neni ulozeny nahled.")
            return
        }
        try {
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            preview.setImageBitmap(bitmap)
            previewBitmap = bitmap
            packedBitmap = Solum.packBitmap(bitmap)
            labelCanvas.setBackgroundPreview(bitmap)
            log("Nacten posledni nahled pro ${device.address}.")
            showLoadedPreviewChoice(bitmap)
        } catch (ex: Throwable) {
            log("Nacteni nahledu selhalo: ${ex.message}")
        }
    }

    private fun showLoadedPreviewChoice(bitmap: Bitmap) {
        val actions = arrayOf("Upravit ulozene jako obrazek", "Prazdne platno", "Jen zobrazit")
        AlertDialog.Builder(this)
            .setTitle("Ulozeny navrh")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        labelCanvas.setPhotoSource(bitmap)
                        syncCanvasPreview()
                        log("Ulozeny nahled je v editoru jako obrazek. Muze se posouvat, zvetsovat a doplnit textem.")
                    }
                    1 -> {
                        clearCanvas()
                    }
                    else -> log("Ulozeny nahled ponechan jen pro zobrazeni.")
                }
            }
            .show()
    }

    private fun renderEditorCard(card: EditorCard): Bitmap {
        val bitmap = Bitmap.createBitmap(Solum.BITMAP_WIDTH, Solum.BITMAP_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val theme = card.theme
        val bg = when (theme) {
            1 -> Color.rgb(224, 177, 0)
            2 -> Color.rgb(178, 34, 34)
            5 -> Color.WHITE
            else -> Color.rgb(247, 244, 234)
        }
        canvas.drawColor(bg)

        if (theme != 5) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 5f
            p.color = Color.rgb(16, 16, 16)
            canvas.drawRoundRect(8f, 8f, 352f, 176f, 14f, 14f, p)
        }

        if (theme == 3 || theme == 4) {
            p.style = Paint.Style.FILL
            p.color = Color.rgb(16, 16, 16)
            canvas.drawRoundRect(16f, 16f, 344f, 58f, 10f, 10f, p)
        }

        val title = card.title.trim().ifBlank { "SOLUM" }
        val main = card.main.trim().ifBlank { "TEXT" }
        val note = card.note.trim()
        val fontScale = when (card.size) {
            1 -> 1.18f
            2 -> 1.45f
            else -> 1.0f
        }
        val align = when (card.align) {
            1 -> Paint.Align.LEFT
            2 -> Paint.Align.RIGHT
            else -> Paint.Align.CENTER
        }
        val x = when (card.align) {
            1 -> 28f
            2 -> 332f
            else -> 180f
        }

        val lines = main.lines().flatMap { wrapLine(it, if (card.size == 2) 11 else 16) }.take(3)
        val titleMode = theme == 4
        if (titleMode) {
            drawText(canvas, title, 180f, 38f, Color.WHITE, 24f, true, Paint.Align.CENTER)
            drawText(canvas, lines.joinToString(" "), x, 106f, Color.rgb(16, 16, 16), 34f * fontScale, true, align)
            if (note.isNotBlank()) drawText(canvas, note, 180f, 158f, Color.rgb(16, 16, 16), 16f, false, Paint.Align.CENTER)
        } else {
            val startY = if (theme == 3) 82f else 58f
            if (theme == 3) {
                drawText(canvas, title, 180f, 38f, Color.WHITE, 24f, true, Paint.Align.CENTER)
            } else if (theme != 5) {
                drawText(canvas, title, 180f, 32f, Color.rgb(16, 16, 16), 19f, true, Paint.Align.CENTER)
            }
            lines.forEachIndexed { index, line ->
                val y = startY + index * (34f * fontScale).coerceAtMost(45f)
                drawText(canvas, line, x, y, Color.rgb(16, 16, 16), if (index == 0) 27f * fontScale else 23f * fontScale, index == 0, align)
            }
            if (note.isNotBlank()) drawText(canvas, note, 180f, 158f, Color.rgb(16, 16, 16), 16f, false, Paint.Align.CENTER)
        }

        drawIcon(canvas, card.icon, theme, bg)
        return bitmap
    }

    private fun drawText(canvas: Canvas, text: String, x: Float, y: Float, color: Int, size: Float, bold: Boolean, align: Paint.Align) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = align
        }
        val bounds = Rect()
        p.getTextBounds(text, 0, text.length, bounds)
        canvas.drawText(text, x, y - bounds.exactCenterY(), p)
    }

    private fun drawIcon(canvas: Canvas, icon: Int, theme: Int, bg: Int) {
        if (icon == 0) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val fg = if (theme == 2) Color.WHITE else Color.rgb(16, 16, 16)
        p.style = Paint.Style.FILL
        p.color = fg
        when (icon) {
            1 -> {
                canvas.drawCircle(326f, 144f, 15f, p)
                p.color = bg
                canvas.drawCircle(326f, 144f, 7f, p)
            }
            2 -> drawText(canvas, "*", 326f, 145f, fg, 34f, true, Paint.Align.CENTER)
            3 -> drawText(canvas, "<3", 326f, 145f, fg, 21f, true, Paint.Align.CENTER)
            4 -> drawText(canvas, "P", 326f, 145f, fg, 26f, true, Paint.Align.CENTER)
            5 -> drawText(canvas, "!", 326f, 145f, fg, 30f, true, Paint.Align.CENTER)
        }
    }

    private fun wrapLine(line: String, maxLen: Int): List<String> {
        val words = line.split(Regex("\\s+")).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isBlank()) word else "$current $word"
            if (candidate.length <= maxLen) {
                current = candidate
            } else {
                if (current.isNotBlank()) out.add(current)
                current = word
            }
        }
        if (current.isNotBlank()) out.add(current)
        return out.ifEmpty { listOf(line.take(maxLen)) }
    }
}

data class CanvasItem(
    var text: String,
    var x: Float,
    var y: Float,
    var size: Float,
    var rotation: Float = 0f,
    var icon: Boolean = false,
    var colorIndex: Int = 0,
    var italic: Boolean = false,
    var fontIndex: Int = 0,
)

class LabelCanvasView(context: Context) : View(context) {
    private val items = mutableListOf<CanvasItem>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var selected: CanvasItem? = null
    private var dragDx = 0f
    private var dragDy = 0f
    private var frame = 1
    private var onChange: (() -> Unit)? = null
    private var onEditRequest: (() -> Unit)? = null
    private var onMenuRequest: (() -> Unit)? = null
    private var backgroundPreview: Bitmap? = null
    private var photoSource: Bitmap? = null
    private var photoScale = 1f
    private var photoDx = 0f
    private var photoDy = 0f
    private var photoRotation = 0f
    private var draggingPhoto = false
    private var lastPhotoX = 0f
    private var lastPhotoY = 0f
    private var gestureMode = 0
    private var startDistance = 1f
    private var startAngle = 0f
    private var startPhotoScale = 1f
    private var startPhotoRotation = 0f
    private var startPhotoDx = 0f
    private var startPhotoDy = 0f
    private var startItemX = 0f
    private var startItemY = 0f
    private var startItemSize = 1f
    private var startItemRotation = 0f
    private var startMidX = 0f
    private var startMidY = 0f
    private var lastTapTime = 0L
    private var lastTapItem: CanvasItem? = null
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f

    init {
        background = GradientDrawable().apply {
            setColor(Color.rgb(226, 239, 241))
            cornerRadius = 18f
            setStroke(2, Color.rgb(184, 211, 218))
        }
        addText("Pizza Daniel")
    }

    fun setOnChange(callback: () -> Unit) {
        onChange = callback
    }

    fun setOnEditRequest(callback: () -> Unit) {
        onEditRequest = callback
    }

    fun setOnMenuRequest(callback: () -> Unit) {
        onMenuRequest = callback
    }

    fun hasSelection(): Boolean = selected != null

    fun addText(value: String) {
        val text = value.trim().ifBlank { "Text" }
        items.add(CanvasItem(text, 180f, 92f, 30f, icon = false))
        selected = items.last()
        backgroundPreview = null
        invalidate()
        onChange?.invoke()
    }

    fun addIcon() {
        val symbols = listOf("*", "!", "P", "<3")
        val next = symbols[items.count { it.icon } % symbols.size]
        items.add(CanvasItem(next, 310f, 135f, 34f, icon = true))
        selected = items.last()
        backgroundPreview = null
        invalidate()
        onChange?.invoke()
    }

    fun addSymbol(value: String) {
        items.add(CanvasItem(value, 300f, 126f, 28f, icon = false))
        selected = items.last()
        backgroundPreview = null
        invalidate()
        onChange?.invoke()
    }

    fun rotateSelected(delta: Float) {
        selected?.let {
            it.rotation += delta
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun resizeSelected(factor: Float) {
        selected?.let {
            it.size = (it.size * factor).coerceIn(10f, 72f)
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun nextColor() {
        selected?.let {
            it.colorIndex = (it.colorIndex + 1) % 4
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun setSelectedColor(index: Int) {
        selected?.let {
            it.colorIndex = index.coerceIn(0, 3)
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun toggleSelectedItalic() {
        selected?.let {
            it.italic = !it.italic
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun setSelectedItalic(value: Boolean) {
        selected?.let {
            it.italic = value
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun nextSelectedFont() {
        selected?.let {
            it.fontIndex = (it.fontIndex + 1) % 3
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun setSelectedFont(index: Int) {
        selected?.let {
            it.fontIndex = index.coerceIn(0, 2)
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun deleteSelected() {
        selected?.let {
            items.remove(it)
            selected = null
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun bringSelectedForward() {
        selected?.let {
            val index = items.indexOf(it)
            if (index >= 0 && index < items.lastIndex) {
                items.removeAt(index)
                items.add(index + 1, it)
                backgroundPreview = null
                invalidate()
                onChange?.invoke()
            }
        }
    }

    fun sendSelectedBackward() {
        selected?.let {
            val index = items.indexOf(it)
            if (index > 0) {
                items.removeAt(index)
                items.add(index - 1, it)
                backgroundPreview = null
                invalidate()
                onChange?.invoke()
            }
        }
    }

    fun resetDesign() {
        backgroundPreview = null
        photoSource = null
        items.clear()
        frame = 1
        addText("Pizza Daniel")
        invalidate()
        onChange?.invoke()
    }

    fun clearCanvas() {
        backgroundPreview = null
        photoSource = null
        items.clear()
        selected = null
        frame = 0
        invalidate()
        onChange?.invoke()
    }

    fun selectedText(): String? = selected?.text

    fun updateSelectedText(value: String) {
        selected?.let {
            it.text = value.trim().ifBlank { "Text" }
            backgroundPreview = null
            invalidate()
            onChange?.invoke()
        }
    }

    fun nextFrame() {
        frame = (frame + 1) % 5
        backgroundPreview = null
        invalidate()
        onChange?.invoke()
    }

    fun setBackgroundPreview(bitmap: Bitmap) {
        backgroundPreview = bitmap
        photoSource = null
        items.clear()
        selected = null
        invalidate()
    }

    fun renderBitmap(): Bitmap {
        backgroundPreview?.let { return it.copy(Bitmap.Config.ARGB_8888, false) }
        val bitmap = Bitmap.createBitmap(Solum.BITMAP_WIDTH, Solum.BITMAP_HEIGHT, Bitmap.Config.ARGB_8888)
        drawLabel(Canvas(bitmap), showSelection = false)
        return bitmap
    }

    fun setPhotoSource(bitmap: Bitmap) {
        backgroundPreview = null
        photoSource = bitmap
        items.clear()
        selected = null
        val coverScale = maxOf(
            Solum.BITMAP_WIDTH / bitmap.width.toFloat(),
            Solum.BITMAP_HEIGHT / bitmap.height.toFloat()
        )
        photoScale = coverScale
        photoRotation = 0f
        photoDx = (Solum.BITMAP_WIDTH - bitmap.width * photoScale) / 2f
        photoDy = (Solum.BITMAP_HEIGHT - bitmap.height * photoScale) / 2f
        invalidate()
        onChange?.invoke()
    }

    fun zoomPhoto(factor: Float) {
        val photo = photoSource ?: return
        val oldScale = photoScale
        photoScale = (photoScale * factor).coerceIn(0.1f, 8f)
        val cx = Solum.BITMAP_WIDTH / 2f
        val cy = Solum.BITMAP_HEIGHT / 2f
        photoDx = cx - (cx - photoDx) * (photoScale / oldScale)
        photoDy = cy - (cy - photoDy) * (photoScale / oldScale)
        clampPhoto(photo)
        invalidate()
        onChange?.invoke()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width / Solum.BITMAP_WIDTH.toFloat(), height / Solum.BITMAP_HEIGHT.toFloat())
        val dx = (width - Solum.BITMAP_WIDTH * scale) / 2f
        val dy = (height - Solum.BITMAP_HEIGHT * scale) / 2f
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)
        backgroundPreview?.let {
            canvas.drawBitmap(it, null, Rect(0, 0, Solum.BITMAP_WIDTH, Solum.BITMAP_HEIGHT), paint)
        } ?: drawLabel(canvas, showSelection = true)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (backgroundPreview != null) {
            backgroundPreview = null
        }
        val scale = min(width / Solum.BITMAP_WIDTH.toFloat(), height / Solum.BITMAP_HEIGHT.toFloat())
        val dx = (width - Solum.BITMAP_WIDTH * scale) / 2f
        val dy = (height - Solum.BITMAP_HEIGHT * scale) / 2f
        val lx = (event.x - dx) / scale
        val ly = (event.y - dy) / scale
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureMode = 1
                selected = hit(lx, ly)
                downTime = event.eventTime
                downX = lx
                downY = ly
                draggingPhoto = selected == null && photoSource != null
                lastPhotoX = lx
                lastPhotoY = ly
                selected?.let {
                    dragDx = lx - it.x
                    dragDy = ly - it.y
                    items.remove(it)
                    items.add(it)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    gestureMode = 2
                    val p1 = toLogical(event.getX(0), event.getY(0))
                    val p2 = toLogical(event.getX(1), event.getY(1))
                    startDistance = distance(p1.first, p1.second, p2.first, p2.second).coerceAtLeast(1f)
                    startAngle = angle(p1.first, p1.second, p2.first, p2.second)
                    startMidX = (p1.first + p2.first) / 2f
                    startMidY = (p1.second + p2.second) / 2f
                    selected?.let {
                        startItemX = it.x
                        startItemY = it.y
                        startItemSize = it.size
                        startItemRotation = it.rotation
                    }
                    photoSource?.let {
                        startPhotoScale = photoScale
                        startPhotoRotation = photoRotation
                        startPhotoDx = photoDx
                        startPhotoDy = photoDy
                    }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureMode == 2 && event.pointerCount >= 2) {
                    val p1 = toLogical(event.getX(0), event.getY(0))
                    val p2 = toLogical(event.getX(1), event.getY(1))
                    val newDistance = distance(p1.first, p1.second, p2.first, p2.second).coerceAtLeast(1f)
                    val newAngle = angle(p1.first, p1.second, p2.first, p2.second)
                    val scaleFactor = newDistance / startDistance
                    val rotationDelta = newAngle - startAngle
                    val midX = (p1.first + p2.first) / 2f
                    val midY = (p1.second + p2.second) / 2f
                    selected?.let {
                        it.x = (startItemX + midX - startMidX).coerceIn(10f, Solum.BITMAP_WIDTH - 10f)
                        it.y = (startItemY + midY - startMidY).coerceIn(12f, Solum.BITMAP_HEIGHT - 12f)
                        it.size = (startItemSize * scaleFactor).coerceIn(10f, (min(Solum.BITMAP_WIDTH, Solum.BITMAP_HEIGHT) * 0.2f).coerceAtLeast(72f))
                        it.rotation = startItemRotation + rotationDelta
                    } ?: photoSource?.let {
                        photoScale = (startPhotoScale * scaleFactor).coerceIn(0.1f, 8f)
                        photoRotation = startPhotoRotation + rotationDelta
                        photoDx = startPhotoDx + midX - startMidX
                        photoDy = startPhotoDy + midY - startMidY
                    }
                    invalidate()
                    onChange?.invoke()
                    return true
                }

                if (gestureMode == 1 && draggingPhoto) {
                    photoDx += lx - lastPhotoX
                    photoDy += ly - lastPhotoY
                    lastPhotoX = lx
                    lastPhotoY = ly
                    photoSource?.let { clampPhoto(it) }
                    invalidate()
                    onChange?.invoke()
                }
                selected?.let {
                    it.x = (lx - dragDx).coerceIn(10f, Solum.BITMAP_WIDTH - 10f)
                    it.y = (ly - dragDy).coerceIn(12f, Solum.BITMAP_HEIGHT - 12f)
                    invalidate()
                    onChange?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val moved = distance(downX, downY, lx, ly)
                if (event.actionMasked == MotionEvent.ACTION_UP && moved < 8f && selected != null) {
                    val tapGap = event.eventTime - lastTapTime
                    if (tapGap < 350 && lastTapItem === selected) {
                        onEditRequest?.invoke()
                        lastTapTime = 0L
                    } else if (event.eventTime - downTime > 550) {
                        onMenuRequest?.invoke()
                    } else {
                        lastTapTime = event.eventTime
                        lastTapItem = selected
                    }
                }
                gestureMode = 0
                draggingPhoto = false
                onChange?.invoke()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                gestureMode = 1
                return true
            }
        }
        return true
    }

    private fun drawLabel(canvas: Canvas, showSelection: Boolean) {
        val w = Solum.BITMAP_WIDTH.toFloat()
        val h = Solum.BITMAP_HEIGHT.toFloat()
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(247, 244, 234)
        canvas.drawRect(0f, 0f, w, h, paint)

        photoSource?.let {
            val photoLayer = Bitmap.createBitmap(Solum.BITMAP_WIDTH, Solum.BITMAP_HEIGHT, Bitmap.Config.ARGB_8888)
            val pc = Canvas(photoLayer)
            pc.drawColor(Color.rgb(247, 244, 234))
            pc.save()
            pc.rotate(photoRotation, photoDx + it.width * photoScale / 2f, photoDy + it.height * photoScale / 2f)
            pc.drawBitmap(it, null, android.graphics.RectF(photoDx, photoDy, photoDx + it.width * photoScale, photoDy + it.height * photoScale), paint)
            pc.restore()
            val bw = Solum.ditherBlackWhite(photoLayer)
            canvas.drawBitmap(bw, 0f, 0f, paint)
        }

        paint.color = Color.rgb(16, 16, 16)
        when (frame) {
            1 -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 5f
                canvas.drawRoundRect(8f, 8f, w - 8f, h - 8f, 14f, 14f, paint)
            }
            2 -> {
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(12f, 12f, w - 12f, (h * 0.3f).coerceAtLeast(56f), 10f, 10f, paint)
            }
            3 -> {
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(224, 177, 0)
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.color = Color.rgb(16, 16, 16)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 5f
                canvas.drawRoundRect(8f, 8f, w - 8f, h - 8f, 14f, 14f, paint)
            }
            4 -> {
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(178, 34, 34)
                canvas.drawRect(0f, 0f, w, h, paint)
            }
        }

        for (item in items) {
            drawItem(canvas, item, showSelection && item == selected)
        }
        if (showSelection) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = Color.rgb(115, 144, 151)
            canvas.drawRect(0f, 0f, Solum.BITMAP_WIDTH.toFloat(), Solum.BITMAP_HEIGHT.toFloat(), paint)
        }
    }

    private fun drawItem(canvas: Canvas, item: CanvasItem, selectedNow: Boolean) {
        canvas.save()
        canvas.rotate(item.rotation, item.x, item.y)
        paint.style = Paint.Style.FILL
        paint.color = itemColor(item)
        paint.textAlign = Paint.Align.CENTER
        val style = if (item.italic) Typeface.BOLD_ITALIC else Typeface.BOLD
        paint.typeface = when {
            item.icon -> Typeface.DEFAULT_BOLD
            item.fontIndex == 1 -> Typeface.create(Typeface.SERIF, style)
            item.fontIndex == 2 -> Typeface.create(Typeface.MONOSPACE, style)
            else -> Typeface.create(Typeface.DEFAULT, style)
        }
        paint.textSize = item.size
        val bounds = Rect()
        paint.getTextBounds(item.text, 0, item.text.length, bounds)
        canvas.drawText(item.text, item.x, item.y - bounds.exactCenterY(), paint)
        if (selectedNow) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = Color.rgb(178, 34, 34)
            canvas.drawRect(
                item.x - bounds.width() / 2f - 8f,
                item.y - bounds.height() / 2f - 8f,
                item.x + bounds.width() / 2f + 8f,
                item.y + bounds.height() / 2f + 8f,
                paint
            )
        }
        canvas.restore()
    }

    private fun hit(x: Float, y: Float): CanvasItem? {
        return items.asReversed().firstOrNull {
            kotlin.math.abs(x - it.x) < 70f && kotlin.math.abs(y - it.y) < 35f
        }
    }

    private fun itemColor(item: CanvasItem): Int {
        return when (item.colorIndex) {
            1 -> Color.rgb(178, 34, 34)
            2 -> Color.rgb(224, 177, 0)
            3 -> Color.WHITE
            else -> if (frame == 4) Color.WHITE else Color.rgb(16, 16, 16)
        }
    }

    private fun clampPhoto(photo: Bitmap) {
        if (photoRotation % 360f != 0f) return
        val w = photo.width * photoScale
        val h = photo.height * photoScale
        if (w <= Solum.BITMAP_WIDTH) {
            photoDx = (Solum.BITMAP_WIDTH - w) / 2f
        } else {
            photoDx = photoDx.coerceIn(Solum.BITMAP_WIDTH - w, 0f)
        }
        if (h <= Solum.BITMAP_HEIGHT) {
            photoDy = (Solum.BITMAP_HEIGHT - h) / 2f
        } else {
            photoDy = photoDy.coerceIn(Solum.BITMAP_HEIGHT - h, 0f)
        }
    }

    private fun toLogical(screenX: Float, screenY: Float): Pair<Float, Float> {
        val scale = min(width / Solum.BITMAP_WIDTH.toFloat(), height / Solum.BITMAP_HEIGHT.toFloat())
        val dx = (width - Solum.BITMAP_WIDTH * scale) / 2f
        val dy = (height - Solum.BITMAP_HEIGHT * scale) / 2f
        return Pair((screenX - dx) / scale, (screenY - dy) / scale)
    }

    private fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        return hypot(x2 - x1, y2 - y1)
    }

    private fun angle(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        return Math.toDegrees(atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())).toFloat()
    }
}

object Solum {
    val SERVICE_UUID: UUID = UUID.fromString("b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4001")
    val COMMAND_RX_UUID: UUID = UUID.fromString("b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4002")
    val RESPONSE_TX_UUID: UUID = UUID.fromString("b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4003")
    val DISPLAY_STATE_UUID: UUID = UUID.fromString("b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4004")
    var activeProfile: PanelProfile = PanelProfile.SMALL
    val BITMAP_WIDTH: Int
        get() = activeProfile.width
    val BITMAP_HEIGHT: Int
        get() = activeProfile.height
    val BITMAP_PACKED_LEN: Int
        get() = activeProfile.packedLen
    const val SAFE_BITMAP_CHUNK_SIZE = 14
    const val CMD_GET_INFO: Byte = 0x02
    const val CMD_BITMAP_BEGIN: Byte = 0x08
    const val CMD_BITMAP_CHUNK: Byte = 0x09
    const val CMD_BITMAP_COMMIT: Byte = 0x0A

    private val palette = arrayOf(
        0x00 to intArrayOf(16, 16, 16),
        0x01 to intArrayOf(247, 244, 234),
        0x02 to intArrayOf(224, 177, 0),
        0x03 to intArrayOf(178, 34, 34),
    )

    fun request(cmd: Byte, seq: Byte, payload: ByteArray = byteArrayOf()): ByteArray {
        return ByteBuffer.allocate(4 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(cmd)
            .put(seq)
            .putShort(payload.size.toShort())
            .put(payload)
            .array()
    }

    fun packBitmap(bitmap: Bitmap): ByteArray {
        val packed = ByteArray(BITMAP_PACKED_LEN)
        val physicalWidth = activeProfile.physicalWidth
        val physicalHeight = activeProfile.physicalHeight
        val bytesPerLine = physicalWidth / 4
        for (physicalY in 0 until physicalHeight) {
            for (group in 0 until bytesPerLine) {
                var value = 0
                for (pixelIndex in 0 until 4) {
                    val physicalX = group * 4 + pixelIndex
                    val logicalX = physicalY
                    val logicalY = if (activeProfile == PanelProfile.BIG) {
                        physicalWidth - 1 - physicalX
                    } else {
                        physicalX
                    }
                    val color = bitmap.getPixel(logicalX, logicalY)
                    val code = labelCode((color shr 16) and 0xff, (color shr 8) and 0xff, color and 0xff)
                    value = (value shl 2) or (code and 0x03)
                }
                packed[physicalY * bytesPerLine + group] = value.toByte()
            }
        }
        return packed
    }

    fun ditherBlackWhite(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val gray = Array(h) { DoubleArray(w) }
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = source.getPixel(x, y)
                val r = (c shr 16) and 0xff
                val g = (c shr 8) and 0xff
                val b = c and 0xff
                var v = 0.299 * r + 0.587 * g + 0.114 * b
                v = ((v - 128.0) * 1.35 + 128.0).coerceIn(0.0, 255.0)
                gray[y][x] = v
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val old = gray[y][x]
                val newValue = if (old < 142.0) 0.0 else 255.0
                val err = old - newValue
                out.setPixel(x, y, if (newValue == 0.0) Color.rgb(16, 16, 16) else Color.rgb(247, 244, 234))
                if (x + 1 < w) gray[y][x + 1] += err * 7.0 / 16.0
                if (y + 1 < h) {
                    if (x > 0) gray[y + 1][x - 1] += err * 3.0 / 16.0
                    gray[y + 1][x] += err * 5.0 / 16.0
                    if (x + 1 < w) gray[y + 1][x + 1] += err * 1.0 / 16.0
                }
            }
        }
        return out
    }

    fun quantizeLabelColors(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until source.height) {
            for (x in 0 until source.width) {
                val c = source.getPixel(x, y)
                val code = labelCode((c shr 16) and 0xff, (c shr 8) and 0xff, c and 0xff)
                out.setPixel(x, y, colorForCode(code))
            }
        }
        return out
    }

    fun quantizePhotoColors(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until source.height) {
            for (x in 0 until source.width) {
                val c = source.getPixel(x, y)
                val code = photoCode((c shr 16) and 0xff, (c shr 8) and 0xff, c and 0xff)
                out.setPixel(x, y, colorForCode(code))
            }
        }
        return out
    }

    private fun colorForCode(code: Int): Int {
        val rgb = palette.first { it.first == code }.second
        return Color.rgb(rgb[0], rgb[1], rgb[2])
    }

    private fun labelCode(r: Int, g: Int, b: Int): Int {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val brightness = (r + g + b) / 3
        if (brightness > 225 && max - min < 45) return 0x01
        if (brightness < 82) return 0x00

        val yellow = r > 150 && g > 125 && b < 120
        if (yellow) return 0x02

        val warmRed = r > 115 && r >= g * 1.2 && r >= b * 1.25
        val orangeToRed = r > 145 && g in 45..124 && b < 95
        if (warmRed || orangeToRed) return 0x03

        val blueOrGreen = g > r * 1.08 || b > r * 1.08
        if (blueOrGreen) return 0x00

        return nearest(r, g, b)
    }

    private fun photoCode(r: Int, g: Int, b: Int): Int {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val brightness = (r + g + b) / 3
        if (brightness > 228 && max - min < 42) return 0x01
        if (brightness < 88) return 0x00

        val yellow = r > 150 && g > 128 && b < 125
        if (yellow) return 0x02

        val clearlyBlueOrGreen = g > r * 1.05 || b > r * 1.05
        if (clearlyBlueOrGreen) return 0x00

        val strongRed = r > 150 && r >= g * 1.45 && r >= b * 1.35
        val darkWarmRed = r > 125 && g < 82 && b < 90
        if (strongRed || darkWarmRed) return 0x03

        if (r > 130 && g in 85..145 && b < 110) return 0x02
        return nearest(r, g, b).let { if (it == 0x03 && brightness < 170) 0x00 else it }
    }

    private fun nearest(r: Int, g: Int, b: Int): Int {
        return palette.minBy { (_, rgb) ->
            (r - rgb[0]).toDouble().pow(2.0) + (g - rgb[1]).toDouble().pow(2.0) + (b - rgb[2]).toDouble().pow(2.0)
        }.first
    }
}

@SuppressLint("MissingPermission")
class SolumClient(
    private val context: Context,
    private val device: BluetoothDevice,
    private val profile: PanelProfile = PanelProfile.SMALL,
) : AutoCloseable {
    private val responses = LinkedBlockingQueue<ByteArray>()
    private val servicesReady = LinkedBlockingQueue<Boolean>()
    private val descriptorWrites = LinkedBlockingQueue<Boolean>()
    private val characteristicWrites = LinkedBlockingQueue<Boolean>()
    private val mtuResults = LinkedBlockingQueue<Int>()
    private var gatt: BluetoothGatt? = null
    private var commandRx: BluetoothGattCharacteristic? = null
    private var responseTx: BluetoothGattCharacteristic? = null
    private var sequence: Byte = 1
    private var bitmapChunkSize = Solum.SAFE_BITMAP_CHUNK_SIZE

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                servicesReady.offer(false)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            Log.d("SolumLabelStudio", "onServicesDiscovered status=$status services=${gatt.services.size}")
            servicesReady.offer(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            Log.d("SolumLabelStudio", "notify ${characteristic.uuid}: ${value.toHex()}")
            responses.offer(value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            Log.d("SolumLabelStudio", "notify old ${characteristic.uuid}: ${characteristic.value.toHex()}")
            responses.offer(characteristic.value)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            Log.d("SolumLabelStudio", "onCharacteristicWrite ${characteristic.uuid} status=$status")
            characteristicWrites.offer(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            Log.d("SolumLabelStudio", "onDescriptorWrite ${descriptor.uuid} status=$status")
            descriptorWrites.offer(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.d("SolumLabelStudio", "onMtuChanged mtu=$mtu status=$status")
            mtuResults.offer(if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23)
        }
    }

    fun inspect(): String {
        val g = connect()
        waitForServices()
        val out = StringBuilder()
        out.appendLine("Device: ${device.name ?: "<bez jmena>"} ${device.address}")
        g.services.forEach { service ->
            out.appendLine("${if (service.uuid == Solum.SERVICE_UUID) "*" else " "} service ${service.uuid}")
            service.characteristics.forEach { c ->
                out.appendLine("  ${if (isSolumCharacteristic(c.uuid)) "*" else " "} char ${c.uuid} props=${c.properties}")
            }
        }
        return out.toString()
    }

    fun connectSolum() {
        val g = connect()
        waitForServices()
        val service = g.getService(Solum.SERVICE_UUID) ?: error("SOLUM service nebyla nalezena.")
        negotiateMtu(g)
        commandRx = service.getCharacteristic(Solum.COMMAND_RX_UUID) ?: error("Command RX chybi.")
        responseTx = service.getCharacteristic(Solum.RESPONSE_TX_UUID) ?: error("Response TX chybi.")
        val tx = responseTx!!
        g.setCharacteristicNotification(tx, true)
        val descriptor = tx.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
        if (descriptor != null) {
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (!g.writeDescriptor(descriptor)) error("Android odmital zapnout notifikace.")
            val ok = descriptorWrites.poll(5, java.util.concurrent.TimeUnit.SECONDS) ?: false
            if (!ok) error("Nepodarilo se zapnout notifikace.")
        }
        Log.d("SolumLabelStudio", "SOLUM connected command=${commandRx?.uuid} response=${responseTx?.uuid}")
    }

    fun getInfo(): String {
        val response = send(Solum.CMD_GET_INFO)
        if (response.size < 16 || response[2].toInt() != 0) return "GET_INFO odpoved: ${response.toHex()}"
        val payload = response.copyOfRange(5, response.size)
        if (payload.size != 11) return "GET_INFO payload ${payload.size} B: ${payload.toHex()}"
        val caps = ByteBuffer.wrap(payload, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val batt = ByteBuffer.wrap(payload, 8, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff
        return "FW ${payload[1]}.${payload[2]}.${payload[3]}, protocol ${payload[0]}, battery ${batt} mV, capabilities 0x${caps.toUInt().toString(16)}, display ${payload[10]}"
    }

    fun uploadBitmap(bitmap: ByteArray, progress: (String) -> Unit) {
        val begin = if (profile.usesBigBitmapProtocol) {
            ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(profile.width.toShort())
                .putShort(profile.height.toShort())
                .putInt(bitmap.size)
                .put(0x01.toByte())
                .put(0x00.toByte())
                .put(0x00.toByte())
                .array()
        } else {
            ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(profile.width.toShort())
                .putShort(profile.height.toShort())
                .putShort(bitmap.size.toShort())
                .put(0x01.toByte())
                .array()
        }
        ensureOk("BITMAP_BEGIN", send(Solum.CMD_BITMAP_BEGIN, begin))
        progress("Android BLE chunk: $bitmapChunkSize B")
        var offset = 0
        while (offset < bitmap.size) {
            val count = min(bitmapChunkSize, bitmap.size - offset)
            val payload = ByteArrayOutputStream()
            if (profile.usesBigBitmapProtocol) {
                payload.write(
                    byteArrayOf(
                        (offset and 0xff).toByte(),
                        ((offset shr 8) and 0xff).toByte(),
                        ((offset shr 16) and 0xff).toByte(),
                        ((offset shr 24) and 0xff).toByte(),
                    )
                )
            } else {
                payload.write(byteArrayOf((offset and 0xff).toByte(), ((offset shr 8) and 0xff).toByte()))
            }
            payload.write(bitmap, offset, count)
            ensureOk("BITMAP_CHUNK @$offset", send(Solum.CMD_BITMAP_CHUNK, payload.toByteArray()))
            offset += count
            val reportStep = if (profile.usesBigBitmapProtocol) 7600 else 1800
            if (offset % reportStep == 0 || offset >= bitmap.size) progress("Odeslano $offset/${bitmap.size} B")
        }
        ensureOk("BITMAP_COMMIT", send(Solum.CMD_BITMAP_COMMIT))
    }

    private fun send(cmd: Byte, payload: ByteArray = byteArrayOf()): ByteArray {
        val seq = sequence
        sequence = ((sequence + 1).toByte()).let { if (it.toInt() == 0) 1 else it }
        val request = Solum.request(cmd, seq, payload)
        responses.clear()
        val c = commandRx ?: error("Klient neni pripojeny.")
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        c.value = request
        Log.d("SolumLabelStudio", "write cmd=0x%02X seq=%d len=%d".format(cmd, seq, request.size))
        if (!gatt!!.writeCharacteristic(c)) {
            error("Android odmital BLE write (${request.size} B).")
        }
        val writeOk = characteristicWrites.poll(5, java.util.concurrent.TimeUnit.SECONDS) ?: false
        if (!writeOk) {
            error("BLE write nebyl potvrzen Androidem (${request.size} B).")
        }
        val response = responses.poll(10, java.util.concurrent.TimeUnit.SECONDS) ?: error("Stitek neodpovedel.")
        if (response[0] != cmd || response[1] != seq) error("Prisla jina odpoved: ${response.toHex()}")
        return response
    }

    private fun ensureOk(command: String, response: ByteArray) {
        if (response.size < 3 || response[2].toInt() != 0) error("$command selhal: ${response.toHex()}")
    }

    private fun connect(): BluetoothGatt {
        if (gatt == null) gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        return gatt!!
    }

    private fun waitForServices() {
        val ok = servicesReady.poll(10, java.util.concurrent.TimeUnit.SECONDS) ?: false
        if (!ok) error("Nepodarilo se nacist GATT sluzby.")
    }

    private fun negotiateMtu(g: BluetoothGatt) {
        bitmapChunkSize = Solum.SAFE_BITMAP_CHUNK_SIZE
        mtuResults.clear()
        if (Build.VERSION.SDK_INT >= 21 && g.requestMtu(247)) {
            val mtu = mtuResults.poll(5, java.util.concurrent.TimeUnit.SECONDS) ?: 23
            val payloadBudget = mtu - 3
            val candidate = payloadBudget - 4 - profile.chunkHeaderSize
            bitmapChunkSize = min(profile.maxChunkData, candidate).coerceAtLeast(Solum.SAFE_BITMAP_CHUNK_SIZE)
            Log.d("SolumLabelStudio", "MTU negotiated mtu=$mtu bitmapChunk=$bitmapChunkSize")
        } else {
            Log.d("SolumLabelStudio", "MTU request not accepted, safe chunk=${Solum.SAFE_BITMAP_CHUNK_SIZE}")
        }
    }

    private fun isSolumCharacteristic(uuid: UUID): Boolean {
        return uuid == Solum.COMMAND_RX_UUID || uuid == Solum.RESPONSE_TX_UUID || uuid == Solum.DISPLAY_STATE_UUID
    }

    override fun close() {
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }
}

private fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }

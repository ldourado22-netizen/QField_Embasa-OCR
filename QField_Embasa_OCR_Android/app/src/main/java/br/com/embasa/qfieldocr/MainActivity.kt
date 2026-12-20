package br.com.embasa.qfieldocr

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    private lateinit var preview: PreviewView
    private lateinit var result: EditText
    private lateinit var status: TextView
    private lateinit var capture: Button
    private lateinit var recordTypeButtons: LinearLayout
    private val recordStatusButtons = linkedMapOf<String, Button>()
    private lateinit var focusMarker: View
    private lateinit var guideBox: View
    private lateinit var cameraFrame: FrameLayout
    private lateinit var capturedPhotoView: ImageView
    private lateinit var captureFacade: Button
    private lateinit var facadeThumb: ImageView
    private lateinit var facadeStatus: TextView
    private lateinit var torchBtn: ToggleButton
    private lateinit var candidatesBox: LinearLayout
    private lateinit var formScroll: ScrollView
    private var capturedPhotoBitmap: Bitmap? = null
    private var capturedFacadeBitmap: Bitmap? = null
    private var requestId: String? = null
    private var capturedOutputFile: File? = null
    private var capturedFacadeOutputFile: File? = null

    private val bg = Executors.newSingleThreadExecutor()
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private var lastLumaCheck = 0L
    private var manualTorch = false
    private var facadeCaptureInProgress = false
    private var noMeterStatus: String? = null

    private var imageCapture: ImageCapture? = null
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var mode = METER
    // Posição do toque, normalizada em relação à área visível da câmera.
    private var focusXNorm: Float? = null
    private var focusYNorm: Float? = null

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) startCamera() else status.text = "Permissão da câmera é necessária."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incomingRequestId = intent.data?.takeIf {
            it.scheme == "qfieldembasa" && it.host == "ocr"
        }?.getQueryParameter("requestId") ?: intent.getStringExtra("request_id")
        requestId = incomingRequestId?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,80}")) }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED) startCamera()
        else permission.launch(Manifest.permission.CAMERA)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
            setBackgroundColor(Color.WHITE)
        }
        root.addView(TextView(this).apply {
            text = "QField_Embasa OCR"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(0, 107, 145))
        })
        root.addView(TextView(this).apply {
            text = "Reconhecimento de texto sem internet"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.DKGRAY)
        })

        val group = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val meter = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Hidrômetro"
            setTextColor(Color.BLACK)
            isChecked = true
        }
        val general = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Texto geral"
            setTextColor(Color.BLACK)
        }
        group.addView(meter)
        group.addView(general)
        group.setOnCheckedChangeListener { _, checked ->
            mode = if (checked == meter.id) METER else GENERAL
            guideBox.visibility = if (mode == METER && capturedPhotoBitmap == null) View.VISIBLE else View.GONE
            status.text = if (mode == METER) {
                "Modo Hidrômetro: toque sobre o código para ajustar o foco."
            } else {
                "Modo Texto geral: toque no texto para ajustar o foco."
            }
        }
        root.addView(group)

        recordTypeButtons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
        }
        recordTypeButtons.addView(TextView(this).apply {
            text = "Tipo de registro — toque em uma opção:"
            textSize = 14f
            setTextColor(Color.rgb(34, 34, 34))
            setPadding(0, dp(3), 0, dp(2))
        })
        if (requestId == null) {
            recordTypeButtons.addView(TextView(this).apply {
                text = "Para gravar o status e o cartão na feição, abra o app pelo formulário do QField."
                textSize = 12f
                setTextColor(Color.DKGRAY)
            })
        }
        val ocrButton = Button(this).apply {
            text = "Leitura do hidrômetro (OCR)"
            isAllCaps = false
            setOnClickListener {
                if (noMeterStatus != null) {
                    noMeterStatus = null
                    clearMeterCapture()
                    result.text.clear()
                    candidatesBox.removeAllViews()
                    result.isFocusable = true
                    result.isFocusableInTouchMode = true
                    capture.text = "FOTOGRAFAR E RECONHECER"
                }
                meter.isChecked = true
                group.visibility = View.VISIBLE
                updateRecordStatusButtons(null)
                status.text = "Modo Hidrômetro: toque sobre o código para ajustar o foco."
            }
        }
        recordTypeButtons.addView(ocrButton, LinearLayout.LayoutParams(-1, dp(44)))
        listOf("S/Lig", "S/Hidr", "S/Acesso", "Suprimida").chunked(2).forEach { rowOptions ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            rowOptions.forEach { selected ->
                val optionButton = Button(this).apply {
                    text = selected
                    isAllCaps = false
                    setOnClickListener {
                        noMeterStatus = selected
                        meter.isChecked = true
                        group.visibility = View.GONE
                        clearMeterCapture()
                        candidatesBox.removeAllViews()
                        result.setText(selected)
                        result.setSelection(result.text.length)
                        result.isFocusable = false
                        result.isFocusableInTouchMode = false
                        capture.text = "GERAR FOTO DO STATUS"
                        updateRecordStatusButtons(selected)
                        status.text = "Situação $selected selecionada. Toque em GERAR FOTO DO STATUS; não será executado OCR."
                    }
                }
                recordStatusButtons[selected] = optionButton
                row.addView(optionButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    setMargins(dp(2), dp(1), dp(2), dp(1))
                })
            }
            recordTypeButtons.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(recordTypeButtons)

        // A moldura permite mostrar o marcador no ponto tocado pelo usuário.
        cameraFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(245))
            setBackgroundColor(Color.BLACK)
        }
        preview = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        cameraFrame.addView(preview)

        capturedPhotoView = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            contentDescription = "Foto capturada; toque para ampliar"
            setOnClickListener { showCapturedPhotoDialog() }
        }
        cameraFrame.addView(capturedPhotoView)

        focusMarker = View(this).apply {
            val ring = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(3), Color.YELLOW)
            }
            background = ring
            visibility = View.GONE
            isClickable = false
        }
        cameraFrame.addView(focusMarker, FrameLayout.LayoutParams(dp(58), dp(58)))

        // Moldura que mostra exatamente a região que será analisada (modo Hidrômetro).
        guideBox = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.WHITE)
            }
            isClickable = false
        }
        cameraFrame.addView(guideBox, FrameLayout.LayoutParams(dp(100), dp(100)))
        preview.post { placeGuide(0.5f, 0.5f) }
        preview.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                focusAt(event.x, event.y)
                true
            } else {
                true
            }
        }
        root.addView(cameraFrame)

        // Lanterna + zoom
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        torchBtn = ToggleButton(this).apply {
            textOn = "LANTERNA ON"
            textOff = "LANTERNA OFF"
            isChecked = false
            setOnClickListener {
                manualTorch = true
                setTorch(isChecked)
            }
        }
        controls.addView(torchBtn, LinearLayout.LayoutParams(0, dp(48), 1.2f))
        controls.addView(TextView(this).apply {
            text = "Zoom"
            setTextColor(Color.DKGRAY)
            setPadding(dp(10), 0, dp(4), 0)
        })
        controls.addView(SeekBar(this).apply {
            max = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) camera?.cameraControl?.setLinearZoom(p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }, LinearLayout.LayoutParams(0, -2, 1.5f))
        root.addView(controls)

        root.addView(TextView(this).apply {
            text = "Toque sobre a plaqueta para focar (a moldura branca segue o toque). Evite reflexo: incline o celular ~20°."
            textSize = 12f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        })

        capture = Button(this).apply {
            text = "FOTOGRAFAR E RECONHECER"
            setOnClickListener {
                if (noMeterStatus != null) createStatusPlaceholder() else takePhoto()
            }
        }
        root.addView(capture)

        captureFacade = Button(this).apply {
            text = "FOTOGRAFAR FACHADA (OPCIONAL)"
            visibility = if (requestId != null) View.VISIBLE else View.GONE
            isEnabled = false
            setOnClickListener { handleFacadeCaptureButton() }
        }
        root.addView(captureFacade)
        val facadeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (requestId != null) View.VISIBLE else View.GONE
        }
        facadeThumb = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(68))
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            contentDescription = "Prévia opcional da foto da fachada"
            setOnClickListener { showFacadePhotoDialog() }
        }
        facadeStatus = TextView(this).apply {
            text = "Sem foto de fachada. A captura é opcional e não passa por OCR."
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(dp(8), 0, 0, 0)
        }
        facadeRow.addView(facadeThumb)
        facadeRow.addView(facadeStatus, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(facadeRow)

        status = TextView(this).apply {
            text = "Enquadre o texto, toque sobre ele para focar e fotografe."
            textSize = 13f
            setTextColor(Color.rgb(55, 55, 55))
            setPadding(0, dp(5), 0, dp(5))
        }
        root.addView(status)

        root.addView(TextView(this).apply {
            text = "Candidatos (toque para usar):"
            textSize = 13f
            setTextColor(Color.rgb(34, 34, 34))
        })
        candidatesBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(HorizontalScrollView(this).apply { addView(candidatesBox) })

        root.addView(TextView(this).apply {
            text = "Resultado (leitura ou situação selecionada):"
            textSize = 14f
            setTextColor(Color.rgb(34, 34, 34))
        })
        result = EditText(this).apply {
            minLines = 2
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            textSize = 17f
            setTextColor(Color.BLACK)
            setHintTextColor(Color.DKGRAY)
            hint = "O texto reconhecido aparecerá aqui"
            setBackgroundColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.GRAY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            // EditText já permite edição e seleção por toque longo; não habilitar
            // seleção permanente para manter o teclado e o cursor funcionando.
            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) formScroll.postDelayed({ scrollResultIntoView() }, 300)
            }
        }
        root.addView(result, LinearLayout.LayoutParams(-1, -2))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply {
            text = if (requestId != null) "ENVIAR AO QFIELD" else "COPIAR TEXTO"
            setOnClickListener { copyText() }
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        row.addView(Button(this).apply {
            text = "LIMPAR"
            setOnClickListener {
                noMeterStatus = null
                updateRecordStatusButtons(null)
                group.visibility = View.VISIBLE
                result.isFocusable = true
                result.isFocusableInTouchMode = true
                capture.text = "FOTOGRAFAR E RECONHECER"
                result.text.clear()
                candidatesBox.removeAllViews()
                discardOutputPhoto()
                clearCapturedPhoto()
                status.text = "Campo limpo."
            }
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(row)

        root.addView(TextView(this).apply {
            text = "EMBASA • Processamento local • Sem histórico"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(102, 102, 102))
        })
        // A foto e os botões de tipo de registro ficam fora da área rolável. Só o formulário sobe
        // quando o teclado abre, mantendo a imagem visível durante a digitação.
        val formContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        while (root.childCount > 4) {
            val child = root.getChildAt(4)
            root.removeViewAt(4)
            formContent.addView(child)
        }
        formScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(formContent)
        }
        root.addView(formScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val keyboardVisible = imeBottom > 0
            val desiredFrameHeight = dp(if (keyboardVisible) 150 else 245)
            val frameParams = cameraFrame.layoutParams as LinearLayout.LayoutParams
            if (frameParams.height != desiredFrameHeight) {
                frameParams.height = desiredFrameHeight
                cameraFrame.layoutParams = frameParams
            }
            // Esconde cabeçalho e botões enquanto se edita para reservar mais
            // altura à foto e ao resultado, sem mover a foto para fora da tela.
            val headerVisibility = if (keyboardVisible) View.GONE else View.VISIBLE
            root.getChildAt(0).visibility = headerVisibility
            root.getChildAt(1).visibility = headerVisibility
            root.getChildAt(2).visibility = if (noMeterStatus != null) View.GONE else headerVisibility
            root.getChildAt(3).visibility = headerVisibility
            if (keyboardVisible && result.hasFocus()) {
                formScroll.post { scrollResultIntoView() }
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun updateRecordStatusButtons(selected: String?) {
        recordStatusButtons.forEach { (label, button) ->
            val isSelected = label == selected
            button.backgroundTintList = ColorStateList.valueOf(
                if (isSelected) Color.rgb(0, 107, 145) else Color.rgb(235, 235, 235)
            )
            button.setTextColor(if (isSelected) Color.WHITE else Color.BLACK)
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                provider = future.get()
                try {
                    bindUseCases(withAnalysis = true)
                } catch (_: Exception) {
                    // Alguns aparelhos não suportam 3 casos de uso ao mesmo tempo.
                    bindUseCases(withAnalysis = false)
                }
                if (torchBtn.isChecked) setTorch(true)
                status.text = "Câmera pronta. Toque sobre a plaqueta para focar."
                if (::captureFacade.isInitialized) {
                    captureFacade.isEnabled = requestId != null
                }
            } catch (e: Exception) {
                status.text = "Erro ao iniciar câmera: ${e.localizedMessage}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindUseCases(withAnalysis: Boolean) {
        val p = provider ?: return
        val cameraPreview = Preview.Builder().build().also {
            it.setSurfaceProvider(preview.surfaceProvider)
        }
        imageCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setFlashMode(ImageCapture.FLASH_MODE_OFF) // a lanterna contínua é melhor que o flash (menos reflexo)
            .build()
        p.unbindAll()
        camera = if (withAnalysis) {
            // Mede o brilho da prévia para sugerir/ligar a lanterna em locais escuros.
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastLumaCheck > 800) {
                    lastLumaCheck = now
                    val buf = proxy.planes[0].buffer
                    val n = buf.remaining()
                    var sum = 0L
                    var cnt = 0
                    var i = 0
                    while (i < n) {
                        sum += buf.get(i).toInt() and 0xFF
                        cnt++
                        i += 37
                    }
                    val luma = if (cnt > 0) (sum / cnt).toInt() else 128
                    runOnUiThread { onLuma(luma) }
                }
                proxy.close()
            }
            p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, cameraPreview, imageCapture, analysis)
        } else {
            p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, cameraPreview, imageCapture)
        }
    }

    private fun setTorch(on: Boolean) {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) {
            torchBtn.isChecked = false
            status.text = "Este aparelho não tem lanterna."
            return
        }
        cam.cameraControl.enableTorch(on)
    }

    private fun onLuma(luma: Int) {
        if (luma >= DARK_LUMA || torchBtn.isChecked) return
        if (camera?.cameraInfo?.hasFlashUnit() != true) return
        if (!manualTorch) {
            // Só liga automaticamente; nunca desliga sozinho. Se o usuário mexeu no botão, só avisa.
            torchBtn.isChecked = true
            setTorch(true)
            status.text = "Pouca luz: lanterna ligada automaticamente."
        } else {
            status.text = "Ambiente escuro: ligue a lanterna para melhorar a leitura."
        }
    }

    /** Posiciona a moldura de análise em torno do ponto (normalizado 0..1) da prévia. */
    private fun placeGuide(cxN: Float, cyN: Float) {
        val pw = preview.width
        val ph = preview.height
        if (pw <= 0 || ph <= 0) return
        val gw = (pw * GUIDE_W).toInt()
        val gh = (ph * GUIDE_H).toInt()
        val lp = guideBox.layoutParams as FrameLayout.LayoutParams
        lp.width = gw
        lp.height = gh
        guideBox.layoutParams = lp
        guideBox.x = (cxN * pw - gw / 2f).coerceIn(0f, (pw - gw).toFloat())
        guideBox.y = (cyN * ph - gh / 2f).coerceIn(0f, (ph - gh).toFloat())
    }

    /**
     * Ajusta foco automático (AF) e exposição automática (AE) no ponto tocado.
     * O marcador amarelo mostra o foco e a moldura branca mostra a área que será lida.
     */
    private fun focusAt(x: Float, y: Float) {
        val activeCamera = camera ?: run {
            status.text = "A câmera ainda não está pronta."
            return
        }

        focusXNorm = (x / preview.width.coerceAtLeast(1)).coerceIn(0f, 1f)
        focusYNorm = (y / preview.height.coerceAtLeast(1)).coerceIn(0f, 1f)
        placeGuide(focusXNorm!!, focusYNorm!!)

        val markerSize = dp(58)
        focusMarker.x = (x - markerSize / 2f).coerceIn(0f, (preview.width - markerSize).toFloat())
        focusMarker.y = (y - markerSize / 2f).coerceIn(0f, (preview.height - markerSize).toFloat())
        focusMarker.visibility = View.VISIBLE
        focusMarker.alpha = 1f

        val point = preview.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(4, TimeUnit.SECONDS).build()

        status.text = "Ajustando foco no ponto selecionado..."
        val future = activeCamera.cameraControl.startFocusAndMetering(action)
        future.addListener({
            try {
                val focusResult = future.get()
                status.text = if (focusResult.isFocusSuccessful) {
                    "Foco ajustado. Confira os números e fotografe."
                } else {
                    "Foco solicitado. Se a imagem estiver nítida, fotografe; se não, afaste um pouco o celular e use o zoom."
                }
            } catch (_: Exception) {
                status.text = "Não foi possível confirmar o foco. Tente tocar novamente sobre os números."
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Remove apenas os dados da captura do hidrômetro; preserva a foto real da fachada. */
    private fun clearMeterCapture() {
        capturedOutputFile?.delete()
        capturedOutputFile = null
        capturedPhotoBitmap = null
        if (::capturedPhotoView.isInitialized) {
            capturedPhotoView.setImageDrawable(null)
            capturedPhotoView.visibility = View.GONE
        }
        if (::preview.isInitialized) preview.visibility = View.VISIBLE
        if (::focusMarker.isInitialized) focusMarker.visibility = View.GONE
        if (::guideBox.isInitialized) {
            guideBox.visibility = if (mode == METER && noMeterStatus == null) View.VISIBLE else View.GONE
        }
        if (::captureFacade.isInitialized) {
            captureFacade.isEnabled = requestId != null && camera != null && !facadeCaptureInProgress
        }
    }

    /** Cria a imagem indicativa exigida pelo formulário quando não há hidrômetro. */
    private fun createStatusPlaceholder() {
        val selected = noMeterStatus ?: return
        capture.isEnabled = false
        status.text = "Gerando imagem indicativa para $selected..."
        val raw = File(cacheDir, "qfield_return/status_${requestId}_${System.currentTimeMillis()}.jpg")
        raw.parentFile?.mkdirs()
        bg.execute {
            try {
                val width = STATUS_CARD_WIDTH
                val height = STATUS_CARD_HEIGHT
                val card = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(card)
                canvas.drawColor(Color.WHITE)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textSize = 64f
                }
                val baseline = height / 2f - (paint.ascent() + paint.descent()) / 2f
                canvas.drawText(selected, width / 2f, baseline, paint)
                FileOutputStream(raw).use { stream ->
                    if (!card.compress(Bitmap.CompressFormat.JPEG, STATUS_CARD_JPEG_QUALITY, stream)) {
                        throw IllegalStateException("Não foi possível criar a imagem do status.")
                    }
                    stream.flush()
                }
                val compact = saveCompactPhoto(card, raw)
                runOnUiThread {
                    val previous = capturedOutputFile
                    capturedOutputFile = compact
                    if (previous != null && previous != compact) previous.delete()
                    showCapturedPhoto(card)
                    result.setText(selected)
                    result.setSelection(result.text.length)
                    capture.text = "REFAZER FOTO DO STATUS"
                    capture.isEnabled = true
                    captureFacade.isEnabled = requestId != null && camera != null && !facadeCaptureInProgress
                    status.text = "Imagem indicativa criada para $selected. Ela será anexada em FotoHidro; OCR não executado."
                }
            } catch (error: Throwable) {
                raw.delete()
                runOnUiThread {
                    capture.isEnabled = true
                    status.text = "Não foi possível gerar a imagem do status: ${error.localizedMessage}"
                }
            }
        }
    }

    private fun takePhoto() {
        val cameraCapture = imageCapture ?: run {
            status.text = "Câmera ainda não está pronta."
            return
        }
        clearCapturedPhoto()
        preview.visibility = View.VISIBLE
        capture.isEnabled = false
        candidatesBox.removeAllViews()
        result.text.clear()
        status.text = "Fotografando..."
        discardOutputPhoto()
        val file = if (requestId != null) {
            val shareDir = File(cacheDir, "qfield_return").apply { mkdirs() }
            File(shareDir, "capture_${requestId}.jpg")
        } else File(cacheDir, "ocr_${System.currentTimeMillis()}.jpg")
        capturedOutputFile = file
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        cameraCapture.takePicture(options, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = recognize(file)
                override fun onError(exc: ImageCaptureException) {
                    file.delete()
                    capturedOutputFile = null
                    capture.isEnabled = true
                    status.text = "Falha na captura: ${exc.localizedMessage}"
                }
            })
    }

    /** O primeiro toque abre a prévia para enquadrar; o segundo aciona o obturador. */
    private fun handleFacadeCaptureButton() {
        if (!facadeCaptureInProgress) {
            openFacadeCapturePreview()
        } else {
            takeFacadePhoto()
        }
    }

    private fun openFacadeCapturePreview() {
        if (requestId == null) {
            facadeStatus.text = "Abra esta função pelo formulário do QField para associar a fachada à feição."
            return
        }
        if (imageCapture == null) {
            facadeStatus.text = "Câmera ainda não está pronta."
            return
        }

        facadeCaptureInProgress = true
        capture.isEnabled = false
        captureFacade.text = "CAPTURAR FACHADA"
        captureFacade.isEnabled = true
        facadeStatus.text = "Enquadre o imóvel na prévia e toque em CAPTURAR FACHADA."
        status.text = "Prévia da fachada: ajuste o enquadramento antes de fotografar."
        capturedPhotoView.visibility = View.GONE
        preview.visibility = View.VISIBLE
        focusMarker.visibility = View.GONE
        guideBox.visibility = View.GONE
    }

    /** Captura a fachada separadamente, sem passar a imagem pelo pipeline de OCR. */
    private fun takeFacadePhoto() {
        if (requestId == null) {
            facadeCaptureInProgress = false
            facadeStatus.text = "Abra esta função pelo formulário do QField para associar a fachada à feição."
            return
        }
        val cameraCapture = imageCapture ?: run {
            facadeStatus.text = "Câmera ainda não está pronta."
            facadeCaptureInProgress = false
            captureFacade.text = if (capturedFacadeOutputFile?.isFile == true) "REFAZER FOTO DA FACHADA" else "FOTOGRAFAR FACHADA (OPCIONAL)"
            captureFacade.isEnabled = requestId != null
            capture.isEnabled = true
            return
        }

        capture.isEnabled = false
        captureFacade.isEnabled = false
        captureFacade.text = "SALVANDO FACHADA..."
        facadeStatus.text = "Capturando e compactando a fachada..."

        val file = File(cacheDir, "qfield_return/facade_${requestId}_${System.currentTimeMillis()}.jpg")
        file.parentFile?.mkdirs()
        file.delete()
        cameraCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    bg.execute {
                        try {
                            val full = loadBitmap(file)
                            val review = scaleForReview(full)
                            val compact = saveCompactPhoto(full, file)
                            runOnUiThread {
                                val previous = capturedFacadeOutputFile
                                capturedFacadeOutputFile = compact
                                if (previous != null && previous != compact) previous.delete()
                                capturedFacadeBitmap = review
                                facadeThumb.setImageBitmap(review)
                                facadeThumb.visibility = View.VISIBLE
                                facadeStatus.text = "Fachada registrada. Toque na miniatura para conferir; sem OCR."
                                captureFacade.text = "REFAZER FOTO DA FACHADA"
                                restoreMeterPhotoAfterFacade()
                                facadeCaptureInProgress = false
                                capture.isEnabled = true
                                captureFacade.isEnabled = requestId != null
                            }
                        } catch (error: Throwable) {
                            file.delete()
                            runOnUiThread {
                                facadeStatus.text = "Não foi possível preparar a fachada: ${error.localizedMessage}"
                                restoreMeterPhotoAfterFacade()
                                facadeCaptureInProgress = false
                                capture.isEnabled = true
                                captureFacade.text = if (capturedFacadeOutputFile?.isFile == true) "REFAZER FOTO DA FACHADA" else "FOTOGRAFAR FACHADA (OPCIONAL)"
                                captureFacade.isEnabled = requestId != null
                            }
                        }
                    }
                }

                override fun onError(exc: ImageCaptureException) {
                    file.delete()
                    facadeStatus.text = "Falha ao fotografar a fachada: ${exc.localizedMessage}"
                    restoreMeterPhotoAfterFacade()
                    facadeCaptureInProgress = false
                    capture.isEnabled = true
                    captureFacade.text = if (capturedFacadeOutputFile?.isFile == true) "REFAZER FOTO DA FACHADA" else "FOTOGRAFAR FACHADA (OPCIONAL)"
                    captureFacade.isEnabled = requestId != null
                }
            }
        )
    }

    private fun restoreMeterPhotoAfterFacade() {
        val meterPhoto = capturedPhotoBitmap
        if (meterPhoto != null) {
            capturedPhotoView.setImageBitmap(meterPhoto)
            capturedPhotoView.visibility = View.VISIBLE
            preview.visibility = View.INVISIBLE
        } else {
            capturedPhotoView.visibility = View.GONE
            preview.visibility = View.VISIBLE
            guideBox.visibility = if (mode == METER) View.VISIBLE else View.GONE
        }
    }

    // ------------------------------------------------------------------
    // Pipeline de OCR: foto -> recorte -> várias versões -> ML Kit -> candidatos
    // ------------------------------------------------------------------

    private fun recognize(file: File) {
        status.text = "Preparando imagem..."
        val meterMode = mode == METER
        val nx = focusXNorm
        val ny = focusYNorm
        val pw = preview.width
        val ph = preview.height
        bg.execute {
            try {
                val full = loadBitmap(file)
                val photoCrop = if (meterMode) {
                    cropForMeter(full, nx, ny, pw, ph, applyOcrScale = false)
                } else full
                val crop = if (meterMode) scaleForOcr(photoCrop) else photoCrop
                val reviewPhoto = scaleForReview(photoCrop)
                val variants = if (meterMode) {
                    // O recorte amplo tolera toque impreciso; o estreito aumenta os caracteres
                    // quando a plaqueta ocupa apenas parte da prévia.
                    val tightCrop = cropForMeter(
                        full, nx, ny, pw, ph,
                        GUIDE_W * TIGHT_CROP_SCALE,
                        GUIDE_H * TIGHT_CROP_SCALE
                    )
                    makeVariants(crop) + makeVariants(tightCrop)
                } else listOf(crop)
                val returnPhoto = if (requestId != null) saveCompactPhoto(photoCrop, file) else null
                if (requestId == null) file.delete()
                runOnUiThread {
                    if (returnPhoto != null) capturedOutputFile = returnPhoto
                    showCapturedPhoto(reviewPhoto)
                    runOcr(variants, meterMode)
                }
            } catch (t: Throwable) {
                file.delete()
                capturedOutputFile = null
                runOnUiThread {
                    capture.isEnabled = true
                    status.text = "Não foi possível processar a imagem: ${t.localizedMessage}"
                }
            }
        }
    }

    private fun runOcr(variants: List<Bitmap>, meterMode: Boolean) {
        status.text = "Reconhecendo no próprio celular (${variants.size} versões da imagem)..."
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val results = arrayOfNulls<Text>(variants.size)
        var pending = variants.size
        variants.forEachIndexed { i, bmp ->
            recognizer.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { results[i] = it }
                .addOnCompleteListener {
                    pending--
                    if (pending == 0) {
                        recognizer.close()
                        capture.isEnabled = !facadeCaptureInProgress
                        showResults(results.filterNotNull(), meterMode)
                    }
                }
        }
    }

    private fun showResults(texts: List<Text>, meterMode: Boolean) {
        if (texts.isEmpty() || texts.all { it.text.isBlank() }) {
            status.text = "Nenhum texto encontrado. Toque na foto para ampliar e confira o enquadramento."
            return
        }
        if (!meterMode) {
            result.setText(texts.first().text.trim())
            result.setSelection(result.text.length)
            status.text = "Confira o texto na foto e corrija antes de copiar."
            return
        }
        val ranked = rankCandidates(texts)
        if (ranked.isEmpty()) {
            // Sem candidato no padrão: mostra as linhas com dígitos da leitura original.
            result.setText(meterText(texts.first().text))
            status.text = "Nenhum código no padrão esperado. Confira a foto e corrija o resultado."
            return
        }
        result.setText(ranked.first())
        result.setSelection(result.text.length)
        candidatesBox.removeAllViews()
        ranked.forEach { cand ->
            candidatesBox.addView(Button(this).apply {
                text = cand
                isAllCaps = false
                textSize = 15f
                setOnClickListener {
                    result.setText(cand)
                    result.setSelection(result.text.length)
                }
            }, LinearLayout.LayoutParams(-2, dp(48)))
        }
        status.text = "Confira o resultado pela foto; toque na imagem para ampliar."
    }

    /** Decodifica a foto, aplica a rotação EXIF e limita o tamanho para não estourar memória. */
    private fun loadBitmap(file: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4000) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
            ?: throw IllegalStateException("imagem inválida")
        val degrees = when (ExifInterface(file.absolutePath)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bmp
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
    }

    /**
     * Recorta a mesma região mostrada na moldura branca. A prévia usa FILL_CENTER, então
     * é preciso compensar o corte central para converter coordenadas da tela em da foto.
     * Depois ajusta a escala (letras pequenas demais ou imagem enorme pioram o OCR).
     */
    private fun cropForMeter(
        src: Bitmap,
        nx: Float?,
        ny: Float?,
        pw: Int,
        ph: Int,
        cropW: Float = GUIDE_W,
        cropH: Float = GUIDE_H,
        applyOcrScale: Boolean = true
    ): Bitmap {
        val cx = nx ?: 0.5f
        val cy = ny ?: 0.5f
        val l = (cx - cropW / 2f).coerceIn(0f, 1f - cropW)
        val t = (cy - cropH / 2f).coerceIn(0f, 1f - cropH)
        val iw = src.width.toFloat()
        val ih = src.height.toFloat()
        if (pw <= 0 || ph <= 0) {
            val x0 = (l * iw).toInt().coerceIn(0, src.width - 2)
            val y0 = (t * ih).toInt().coerceIn(0, src.height - 2)
            val x1 = ((l + cropW) * iw).toInt().coerceIn(x0 + 1, src.width)
            val y1 = ((t + cropH) * ih).toInt().coerceIn(y0 + 1, src.height)
            val fallbackCrop = Bitmap.createBitmap(src, x0, y0, x1 - x0, y1 - y0)
            return if (applyOcrScale) scaleForOcr(fallbackCrop) else fallbackCrop
        }
        val imageAspect = iw / ih
        val previewAspect = pw.toFloat() / ph
        fun mx(v: Float) = if (imageAspect > previewAspect) {
            val f = previewAspect / imageAspect
            (1f - f) / 2f + v * f
        } else v
        fun my(v: Float) = if (imageAspect < previewAspect) {
            val f = imageAspect / previewAspect
            (1f - f) / 2f + v * f
        } else v
        val x0 = (mx(l) * iw).toInt().coerceIn(0, src.width - 2)
        val y0 = (my(t) * ih).toInt().coerceIn(0, src.height - 2)
        val x1 = (mx(l + cropW) * iw).toInt().coerceIn(x0 + 1, src.width)
        val y1 = (my(t + cropH) * ih).toInt().coerceIn(y0 + 1, src.height)
        val crop = Bitmap.createBitmap(src, x0, y0, x1 - x0, y1 - y0)
        return if (applyOcrScale) scaleForOcr(crop) else crop
    }

    private fun scaleForOcr(b: Bitmap): Bitmap {
        val w = b.width
        val factor = when {
            w < 1400 -> minOf(3f, 1400f / w)
            w > 2000 -> 2000f / w
            else -> 1f
        }
        if (factor == 1f) return b
        return Bitmap.createScaledBitmap(b, (b.width * factor).toInt(), (b.height * factor).toInt(), true)
    }

    /**
     * Gera versões da imagem que realçam números em relevo/pintura:
     *  0) original;
     *  1) cinza com contraste esticado;
     *  2) canal vermelho invertido: letras douradas (R alto) sobre tinta azul (R baixo) viram
     *     texto escuro em fundo claro;
     *  3) vermelho menos azul, invertido: mesma ideia, mais forte contra o azul.
     * O ML Kit lê todas e os candidatos que aparecem em várias versões ganham mais pontos.
     */
    private fun makeVariants(src: Bitmap): List<Bitmap> {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val gray = IntArray(px.size)
        val red = IntArray(px.size)
        val rb = IntArray(px.size)
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = (299 * r + 587 * g + 114 * b) / 1000
            red[i] = r
            rb[i] = (r - b + 255) / 2
        }
        return listOf(
            src,
            toBitmap(stretch(gray), w, h, invert = false),
            toBitmap(stretch(red), w, h, invert = true),
            toBitmap(stretch(rb), w, h, invert = true)
        )
    }

    /** Estica o histograma entre os percentis 1% e 99%. */
    private fun stretch(ch: IntArray): IntArray {
        val hist = IntArray(256)
        ch.forEach { hist[it.coerceIn(0, 255)]++ }
        val total = ch.size
        var acc = 0
        var lo = 0
        var hi = 255
        for (v in 0..255) { acc += hist[v]; if (acc >= total * 0.01) { lo = v; break } }
        acc = 0
        for (v in 255 downTo 0) { acc += hist[v]; if (acc >= total * 0.01) { hi = v; break } }
        if (hi - lo < 10) return ch
        return IntArray(ch.size) { ((ch[it] - lo) * 255 / (hi - lo)).coerceIn(0, 255) }
    }

    private fun toBitmap(ch: IntArray, w: Int, h: Int, invert: Boolean): Bitmap {
        val out = IntArray(ch.size) {
            val v = if (invert) 255 - ch[it] else ch[it]
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    // ------------------------------------------------------------------
    // Candidatos
    // ------------------------------------------------------------------

    /** Em tokens majoritariamente numéricos, troca letras parecidas (O->0, I->1...). */
    private fun fixDigits(s: String): String {
        if (s.isEmpty() || s.count(Char::isDigit) < s.length * 0.6) return s
        return s.map {
            when (it) {
                'O', 'Q', 'D' -> '0'
                'I', 'L' -> '1'
                'S' -> '5'
                'B' -> '8'
                'Z' -> '2'
                else -> it
            }
        }.joinToString("")
    }

    /** Prefixos como A13N / A22HW / Y17K: letra + 2 dígitos. Corrige "AI3N" -> "A13N". */
    private fun fixPrefix(s: String): String {
        if (s.length !in 4..7 || !s[0].isLetter() || s.none(Char::isDigit)) return s
        val c = s.toCharArray()
        for (i in 1..2) {
            c[i] = when (c[i]) {
                'O', 'Q', 'D' -> '0'
                'I', 'L' -> '1'
                'S' -> '5'
                'B' -> '8'
                'Z' -> '2'
                else -> c[i]
            }
        }
        return String(c)
    }

    private fun isPrefix(a: String) =
        a.length in 3..7 && a.any(Char::isLetter) && a.any(Char::isDigit)

    private fun isSerial(b: String) = b.length in 5..9 && b.all(Char::isDigit)

    /**
     * Junta o que cada versão da imagem leu. Gera candidatos:
     *  - números soltos (ex.: 304882);
     *  - prefixo + número em linhas consecutivas (ex.: A13N + 304882 -> A13N304882).
     * Pontuação: votos (em quantas versões apareceu) + bônus pelo formato esperado.
     */
    private fun rankCandidates(texts: List<Text>): List<String> {
        val votes = HashMap<String, MutableSet<Int>>()
        texts.forEachIndexed { vi, t ->
            val tokens = ArrayList<String>()
            t.textBlocks.flatMap { it.lines }
                .sortedBy { it.boundingBox?.top ?: 0 }
                .forEach { line ->
                    line.text.uppercase().split(Regex("\\s+")).forEach { raw ->
                        val clean = raw.filter(Char::isLetterOrDigit)
                        if (clean.length >= 3) tokens.add(fixPrefix(fixDigits(clean)))
                    }
                }
            val found = HashSet<String>()
            for (i in tokens.indices) {
                val a = tokens[i]
                if (a != "EMBASA" && a.length >= 4 && a.any(Char::isDigit)) found.add(a)
                if (i + 1 < tokens.size && isPrefix(a) && isSerial(tokens[i + 1])) {
                    found.add(a + tokens[i + 1])
                }
            }
            found.forEach { votes.getOrPut(it) { mutableSetOf() }.add(vi) }
        }
        return votes.entries
            .map { (cand, v) ->
                var score = v.size * 10
                if (COMBO.matches(cand)) score += 8
                else if (cand.length in 5..9 && cand.all(Char::isDigit)) score += 4
                if (cand.length < 5) score -= 3
                cand to score
            }
            .sortedByDescending { it.second }
            .take(6)
            .map { it.first }
    }

    /** Plano B: linhas com dígitos do texto lido (comportamento antigo). */
    private fun meterText(raw: String): String {
        val lines = raw.lines()
            .map { line -> line.trim().filter { it.isLetterOrDigit() || it.isWhitespace() } }
            .filter { line -> line.any(Char::isDigit) && line.count(Char::isLetterOrDigit) >= 4 }
        val alphanumeric = lines.filter { line ->
            line.any(Char::isLetter) && line.any(Char::isDigit)
        }
        val numeric = lines.filter { line -> line.any(Char::isDigit) }
        return (alphanumeric.ifEmpty { numeric.ifEmpty { lines } })
            .joinToString("\n")
            .take(30)
    }

    private fun copyText() {
        val start = result.selectionStart
        val end = result.selectionEnd
        val text = if (start >= 0 && end >= 0 && start != end)
            result.text.substring(minOf(start, end), maxOf(start, end))
        else result.text.toString()
        if (requestId != null) {
            if (text.isBlank()) {
                Toast.makeText(this, "Informe a leitura ou selecione uma situação sem hidrômetro.", Toast.LENGTH_LONG).show()
                return
            }
            if (capturedOutputFile?.isFile != true) {
                Toast.makeText(this, "Gere a foto do status ou faça a captura do hidrômetro antes de enviar.", Toast.LENGTH_LONG).show()
                return
            }
            returnToQField(text.trim())
            return
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Não há texto para copiar.", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Texto OCR", text.trim()))
        val inputMethodManager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        inputMethodManager.hideSoftInputFromWindow(result.windowToken, 0)
        result.text.clear()
        result.clearFocus()
        candidatesBox.removeAllViews()
        clearCapturedPhoto()
        status.text = "Texto copiado. Retornando ao app anterior..."
        Toast.makeText(this, "Texto copiado. Voltando ao QField.", Toast.LENGTH_SHORT).show()
        window.decorView.postDelayed({ moveTaskToBack(true) }, 300)
    }

    private fun returnToQField(text: String) {
        val currentRequestId = requestId ?: return
        val imageFile = capturedOutputFile?.takeIf { it.isFile }
        val facadeFile = capturedFacadeOutputFile?.takeIf { it.isFile }
        if (imageFile == null && facadeFile == null) {
            Toast.makeText(this, "Nenhuma foto válida para associar à feição.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val photoUri = imageFile?.let {
                FileProvider.getUriForFile(this, "$packageName.ocrfiles", it)
            }
            val facadeUri = facadeFile?.let {
                FileProvider.getUriForFile(this, "$packageName.ocrfiles", it)
            }
            val resultData = Intent().apply {
                putExtra("request_id", currentRequestId)
                putExtra("ocr_text", text)
                if (photoUri != null) putExtra("photo_uri", photoUri.toString())
                if (facadeUri != null) putExtra("facade_photo_uri", facadeUri.toString())
                clipData = when {
                    photoUri != null -> ClipData.newUri(contentResolver, "Foto do hidrômetro", photoUri).apply {
                        if (facadeUri != null) addItem(ClipData.Item(facadeUri))
                    }
                    facadeUri != null -> ClipData.newUri(contentResolver, "Foto da fachada", facadeUri)
                    else -> null
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            setResult(Activity.RESULT_OK, resultData)
            capturedOutputFile = null // QField copia o conteúdo enquanto a permissão URI estiver vigente.
            capturedFacadeOutputFile = null
            result.text.clear()
            candidatesBox.removeAllViews()
            clearCapturedPhoto()
            finish()
        } catch (error: Exception) {
            Toast.makeText(this, "Não foi possível devolver a foto: ${error.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private fun discardOutputPhoto() {
        capturedOutputFile?.delete()
        capturedOutputFile = null
        capturedFacadeOutputFile?.delete()
        capturedFacadeOutputFile = null
        capturedFacadeBitmap = null
        facadeCaptureInProgress = false
        if (::facadeThumb.isInitialized) {
            facadeThumb.setImageDrawable(null)
            facadeThumb.visibility = View.GONE
            facadeStatus.text = "Sem foto de fachada. A captura é opcional e não passa por OCR."
            captureFacade.text = "FOTOGRAFAR FACHADA (OPCIONAL)"
            captureFacade.isEnabled = requestId != null && camera != null
        }
    }

    /** Leva o campo de edição para o topo, sem depender da detecção de sobreposição do teclado. */
    private fun scrollResultIntoView() {
        if (!::formScroll.isInitialized || !result.hasFocus()) return
        val targetY = (result.top - dp(44)).coerceAtLeast(0)
        formScroll.scrollTo(0, targetY)
    }

    private fun scaleForReview(src: Bitmap): Bitmap {
        val largestSide = maxOf(src.width, src.height)
        if (largestSide <= MAX_REVIEW_SIDE) return src
        val factor = MAX_REVIEW_SIDE.toFloat() / largestSide
        return Bitmap.createScaledBitmap(
            src,
            (src.width * factor).toInt().coerceAtLeast(1),
            (src.height * factor).toInt().coerceAtLeast(1),
            true
        )
    }

    /** Salva para o QField só o recorte útil, reduzido e comprimido em JPEG. */
    private fun saveCompactPhoto(src: Bitmap, sourceFile: File): File {
        val largestSide = maxOf(src.width, src.height)
        val storedBitmap = if (largestSide <= MAX_STORED_PHOTO_SIDE) src else {
            val factor = MAX_STORED_PHOTO_SIDE.toFloat() / largestSide
            Bitmap.createScaledBitmap(
                src,
                (src.width * factor).toInt().coerceAtLeast(1),
                (src.height * factor).toInt().coerceAtLeast(1),
                true
            )
        }
        val output = File(sourceFile.parentFile, "${sourceFile.nameWithoutExtension}_qfield.jpg")
        val temporary = File(sourceFile.parentFile, "${output.name}.part")
        FileOutputStream(temporary).use { stream ->
            if (!storedBitmap.compress(Bitmap.CompressFormat.JPEG, STORED_PHOTO_JPEG_QUALITY, stream)) {
                throw IllegalStateException("Não foi possível compactar a foto para o QField.")
            }
            stream.flush()
        }
        if (output.exists() && !output.delete()) {
            temporary.delete()
            throw IllegalStateException("Não foi possível substituir a foto compactada anterior.")
        }
        if (!temporary.renameTo(output)) {
            temporary.delete()
            throw IllegalStateException("Não foi possível concluir a gravação da foto compactada.")
        }
        sourceFile.delete()
        return output
    }

    private fun showCapturedPhoto(bitmap: Bitmap) {
        capturedPhotoBitmap = bitmap
        if (::captureFacade.isInitialized) captureFacade.isEnabled = requestId != null && camera != null && !facadeCaptureInProgress
        capturedPhotoView.setImageBitmap(bitmap)
        capturedPhotoView.visibility = View.VISIBLE
        preview.visibility = View.INVISIBLE
        focusMarker.visibility = View.GONE
        guideBox.visibility = View.GONE
    }

    private fun clearCapturedPhoto() {
        capturedPhotoView.setImageDrawable(null)
        capturedPhotoBitmap = null
        capturedPhotoView.visibility = View.GONE
        preview.visibility = View.VISIBLE
        focusMarker.visibility = View.GONE
        guideBox.visibility = if (mode == METER) View.VISIBLE else View.GONE
    }

    private fun showFacadePhotoDialog() {
        val bitmap = capturedFacadeBitmap ?: return
        val image = ImageView(this).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Foto da fachada — conferência")
            .setView(image)
            .setPositiveButton("FECHAR", null)
            .show()
    }

    private fun showCapturedPhotoDialog() {
        val bitmap = capturedPhotoBitmap ?: return
        val image = ImageView(this).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val content = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(image, FrameLayout.LayoutParams(-1, -1))
        }
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Foto capturada")
            .setView(content)
            .setPositiveButton("FECHAR", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                (resources.displayMetrics.heightPixels * 0.76f).toInt()
            )
        }
        dialog.show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        provider?.unbindAll()
        capturedOutputFile?.delete()
        capturedFacadeOutputFile?.delete()
        bg.shutdown()
        analysisExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val METER = 0
        private const val GENERAL = 1
        // Área analisada, em fração da prévia (a moldura branca usa os mesmos valores).
        private const val GUIDE_W = 0.86f
        private const val GUIDE_H = 0.44f
        private const val TIGHT_CROP_SCALE = 0.72f
        private const val MAX_REVIEW_SIDE = 2200
        private const val MAX_STORED_PHOTO_SIDE = 1600
        private const val STATUS_CARD_WIDTH = 800
        private const val STATUS_CARD_HEIGHT = 450
        private const val STATUS_CARD_JPEG_QUALITY = 82
        private const val STORED_PHOTO_JPEG_QUALITY = 82
        // Brilho médio (0-255) abaixo do qual a lanterna é sugerida/ligada.
        private const val DARK_LUMA = 45
        // Ex.: A13N304882, A22HW0041164, Y17K000567
        private val COMBO = Regex("^[A-Z]{1,2}\\d{2}[A-Z]{0,2}\\d{5,9}$")
    }
}

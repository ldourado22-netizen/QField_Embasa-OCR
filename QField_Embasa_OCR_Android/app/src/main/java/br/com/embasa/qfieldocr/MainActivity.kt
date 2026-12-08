package br.com.embasa.qfieldocr

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    private lateinit var preview: PreviewView
    private lateinit var result: EditText
    private lateinit var status: TextView
    private lateinit var capture: Button
    private lateinit var focusMarker: View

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
            status.text = if (mode == METER) {
                "Modo Hidrômetro: toque sobre o código para ajustar o foco."
            } else {
                "Modo Texto geral: toque no texto para ajustar o foco."
            }
        }
        root.addView(group)

        // A moldura permite mostrar o marcador no ponto tocado pelo usuário.
        val cameraFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(245))
            setBackgroundColor(Color.BLACK)
        }
        preview = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        cameraFrame.addView(preview)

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
        preview.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                focusAt(event.x, event.y)
                true
            } else {
                true
            }
        }
        root.addView(cameraFrame)

        root.addView(TextView(this).apply {
            text = "Toque sobre o código do hidrômetro para focar e depois fotografe."
            textSize = 12f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        })

        capture = Button(this).apply {
            text = "FOTOGRAFAR E RECONHECER"
            setOnClickListener { takePhoto() }
        }
        root.addView(capture)

        status = TextView(this).apply {
            text = "Enquadre o texto, toque sobre ele para focar e fotografe."
            textSize = 13f
            setTextColor(Color.rgb(55, 55, 55))
            setPadding(0, dp(5), 0, dp(5))
        }
        root.addView(status)

        root.addView(TextView(this).apply {
            text = "Resultado (texto preto, editável e selecionável):"
            textSize = 14f
            setTextColor(Color.rgb(34, 34, 34))
        })
        result = EditText(this).apply {
            minLines = 3
            maxLines = 7
            gravity = Gravity.TOP or Gravity.START
            textSize = 17f
            setTextColor(Color.BLACK)
            setHintTextColor(Color.DKGRAY)
            hint = "O texto reconhecido aparecerá aqui"
            setBackgroundColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.GRAY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setTextIsSelectable(true)
        }
        root.addView(result, LinearLayout.LayoutParams(-1, 0, 1f))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply {
            text = "COPIAR TEXTO"
            setOnClickListener { copyText() }
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        row.addView(Button(this).apply {
            text = "LIMPAR"
            setOnClickListener {
                result.text.clear()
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
        setContentView(root)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                provider = future.get()
                val cameraPreview = Preview.Builder().build().also {
                    it.setSurfaceProvider(preview.surfaceProvider)
                }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                provider?.unbindAll()
                camera = provider?.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    cameraPreview,
                    imageCapture
                )
                status.text = "Câmera pronta. Toque sobre o código para ajustar o foco."
            } catch (e: Exception) {
                status.text = "Erro ao iniciar câmera: ${e.localizedMessage}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * Ajusta foco automático (AF) e exposição automática (AE) no ponto tocado.
     * O marcador amarelo mostra visualmente a região escolhida.
     */
    private fun focusAt(x: Float, y: Float) {
        val activeCamera = camera ?: run {
            status.text = "A câmera ainda não está pronta."
            return
        }

        focusXNorm = (x / preview.width.coerceAtLeast(1)).coerceIn(0f, 1f)
        focusYNorm = (y / preview.height.coerceAtLeast(1)).coerceIn(0f, 1f)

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
                    "Foco solicitado. Se a imagem estiver nítida, fotografe; se não, aproxime ou afaste um pouco."
                }
            } catch (_: Exception) {
                status.text = "Não foi possível confirmar o foco. Tente tocar novamente sobre os números."
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhoto() {
        val cameraCapture = imageCapture ?: run {
            status.text = "Câmera ainda não está pronta."
            return
        }
        capture.isEnabled = false
        status.text = "Fotografando..."
        val file = File(cacheDir, "ocr_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        cameraCapture.takePicture(options, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = recognize(file)
                override fun onError(exc: ImageCaptureException) {
                    file.delete()
                    capture.isEnabled = true
                    status.text = "Falha na captura: ${exc.localizedMessage}"
                }
            })
    }

    private fun recognize(file: File) {
        status.text = "Reconhecendo no próprio celular..."
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val image = InputImage.fromFilePath(this, android.net.Uri.fromFile(file))
            recognizer.process(image)
                .addOnSuccessListener { text ->
                    // Primeiro tenta usar somente as linhas próximas ao ponto tocado.
                    // Se nada for encontrado nessa região, mantém a leitura da imagem inteira.
                    val nearbyLines = linesNearFocus(text, image)
                    val usedFocusRegion = nearbyLines.isNotEmpty()
                    val raw = (if (usedFocusRegion) nearbyLines else text.text.lines())
                        .joinToString("\n").trim()
                    if (raw.isBlank()) {
                        status.text = "Nenhum texto encontrado. Toque sobre o código do hidrômetro para priorizar essa região e tente novamente."
                    } else {
                        val recognized = if (mode == METER) meterText(raw) else raw
                        result.setText(recognized)
                        result.setSelection(result.text.length)
                        status.text = if (usedFocusRegion) {
                            "Leitura priorizada na região do círculo amarelo. Confira e corrija antes de copiar."
                        } else {
                            "Texto não identificado perto do foco; foi usada a imagem inteira. Confira o resultado."
                        }
                    }
                }
                .addOnFailureListener {
                    status.text = "Erro no OCR: ${it.localizedMessage}"
                }
                .addOnCompleteListener {
                    file.delete()
                    recognizer.close()
                    capture.isEnabled = true
                }
        } catch (e: Exception) {
            file.delete()
            recognizer.close()
            capture.isEnabled = true
            status.text = "Não foi possível ler a imagem: ${e.localizedMessage}"
        }
    }

    /**
     * Retorna as linhas cujo centro está próximo do ponto tocado na prévia.
     * A prévia usa FILL_CENTER; por isso é necessário compensar o recorte central
     * antes de comparar as coordenadas com as caixas retornadas pelo ML Kit.
     */
    private fun linesNearFocus(
        recognizedText: com.google.mlkit.vision.text.Text,
        image: InputImage
    ): List<String> {
        val nx = focusXNorm ?: return emptyList()
        val ny = focusYNorm ?: return emptyList()

        val rotated = image.rotationDegrees == 90 || image.rotationDegrees == 270
        val imageWidth = (if (rotated) image.height else image.width).toFloat()
        val imageHeight = (if (rotated) image.width else image.height).toFloat()
        if (imageWidth <= 0f || imageHeight <= 0f || preview.height <= 0) return emptyList()

        val imageAspect = imageWidth / imageHeight
        val previewAspect = preview.width.toFloat() / preview.height.toFloat()
        var imageX = nx
        var imageY = ny
        if (imageAspect > previewAspect) {
            val visibleFraction = previewAspect / imageAspect
            imageX = (1f - visibleFraction) / 2f + nx * visibleFraction
        } else if (imageAspect < previewAspect) {
            val visibleFraction = imageAspect / previewAspect
            imageY = (1f - visibleFraction) / 2f + ny * visibleFraction
        }

        val centerX = imageX * imageWidth
        val centerY = imageY * imageHeight
        val halfWidth = imageWidth * 0.18f
        val halfHeight = imageHeight * 0.16f

        return recognizedText.textBlocks
            .flatMap { it.lines }
            .filter { line ->
                val bounds = line.boundingBox ?: return@filter false
                val lineX = (bounds.left + bounds.right) / 2f
                val lineY = (bounds.top + bounds.bottom) / 2f
                kotlin.math.abs(lineX - centerX) <= halfWidth &&
                    kotlin.math.abs(lineY - centerY) <= halfHeight
            }
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
    }

    /** No modo hidrômetro, preserva códigos mistos, como Y17K000567. */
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
        if (text.isBlank()) {
            Toast.makeText(this, "Não há texto para copiar.", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Texto OCR", text.trim()))
        Toast.makeText(this, "Copiado. Volte ao QField e cole no campo.", Toast.LENGTH_LONG).show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        provider?.unbindAll()
        super.onDestroy()
    }

    companion object {
        private const val METER = 0
        private const val GENERAL = 1
    }
}

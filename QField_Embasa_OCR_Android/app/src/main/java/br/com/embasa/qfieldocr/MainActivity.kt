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
                "Modo Hidrômetro: toque sobre os números para ajustar o foco."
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
            text = "Toque sobre o número do hidrômetro para focar e depois fotografe."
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
                status.text = "Câmera pronta. Toque sobre os números para ajustar o foco."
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
                    val raw = text.text.trim()
                    if (raw.isBlank()) {
                        status.text = "Nenhum texto encontrado. Toque sobre os números para focar, aproxime a câmera e tente novamente."
                    } else {
                        result.setText(if (mode == METER) meterText(raw) else raw)
                        result.setSelection(result.text.length)
                        status.text = "Leitura concluída. Confira e corrija antes de copiar."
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

    private fun meterText(raw: String): String {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val numeric = lines.filter { line -> line.any(Char::isDigit) }
        return (numeric.ifEmpty { lines }).joinToString("\n").take(15)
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

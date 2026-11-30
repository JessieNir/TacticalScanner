package com.example.tacticalopticalreceiver

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var tvLiveStatus: TextView
    private lateinit var resultContainer: LinearLayout
    private lateinit var ivCroppedResult: ImageView
    private lateinit var tvVerifiedCoords: TextView
    private lateinit var tvVerifiedHash: TextView
    private lateinit var tvStatusBadge: TextView
    private lateinit var fabScanAction: FloatingActionButton

    private val isScanningActive = AtomicBoolean(false)
    private val isLocked = AtomicBoolean(false)
    private val isProcessingFrame = AtomicBoolean(false)
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private lateinit var arucoDetector: ArucoDetector

    private val coordsRegex = Regex("""(\d{2}\.\d{5},\s*\d{2}\.\d{5})""")
    private val hashRegex = Regex("""HASH[:\s]*([0-9A-Fa-f]{8})""")

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                startCamera()
            } else {
                Toast.makeText(this, "נדרשת הרשאת מצלמה", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OpenCVLoader.initDebug()
        arucoDetector = ArucoDetector(
            Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50),
            DetectorParameters()
        )
        setupUI()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun setupUI() {
        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(15, 23, 30))
        }

        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // כותרת בראש המסך: "מדמה אול"ר"
        val tvHeader = TextView(this).apply {
            text = "מדמה אול\"ר"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(13, 42, 74))
            gravity = Gravity.CENTER
            setPadding(16, 28, 16, 28)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        mainColumn.addView(tvHeader)

        val contentArea = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1.0f
            )
        }

        previewView = PreviewView(this)
        contentArea.addView(previewView)

        tvLiveStatus = TextView(this).apply {
            text = "לחץ על כפתור הצילום מימין למטה להפעלת הסריקה והעיבוד"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(190, 0, 0, 0))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(24, 28, 24, 28)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        contentArea.addView(tvLiveStatus)

        // חלונית התוצאה המיושרת והמאומתת
        resultContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(18, 24, 32))
            setPadding(28, 28, 28, 80)
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        ivCroppedResult = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1.0f
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        tvVerifiedCoords = TextView(this).apply {
            textSize = 23f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 20, 0, 6)
        }

        tvVerifiedHash = TextView(this).apply {
            textSize = 20f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.LTGRAY)
            setPadding(0, 4, 0, 10)
        }

        tvStatusBadge = TextView(this).apply {
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.rgb(0, 230, 118))
            setPadding(16, 8, 16, 16)
        }

        resultContainer.addView(ivCroppedResult)
        resultContainer.addView(tvVerifiedCoords)
        resultContainer.addView(tvVerifiedHash)
        resultContainer.addView(tvStatusBadge)
        contentArea.addView(resultContainer)

        mainColumn.addView(contentArea)
        rootFrame.addView(mainColumn)

        // כפתור קטן בצד ימין למטה להפעלת הצילום והעיבוד
        fabScanAction = FloatingActionButton(this).apply {
            size = FloatingActionButton.SIZE_MINI
            setImageResource(android.R.drawable.ic_menu_camera)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.rgb(0, 122, 255))
            contentDescription = "הפעל סריקה ועיבוד"
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.RIGHT
            ).apply {
                setMargins(32, 32, 32, 32)
            }
            setOnClickListener { triggerScanAndProcess() }
        }

        rootFrame.addView(fabScanAction)
        setContentView(rootFrame)
    }

    private fun triggerScanAndProcess() {
        isLocked.set(false)
        isScanningActive.set(true)
        resultContainer.visibility = View.GONE
        tvLiveStatus.text = "מעבד פריימים... כוון אל מסך מדמה הישל\"ט"
        tvLiveStatus.setTextColor(Color.YELLOW)
        fabScanAction.backgroundTintList = ColorStateList.valueOf(Color.rgb(255, 152, 0))
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setTargetResolution(android.util.Size(1280, 720))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        processFrame(imageProxy)
                    }
                }

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalyzer)
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun processFrame(imageProxy: ImageProxy) {
        if (!isScanningActive.get() || isLocked.get() || !isProcessingFrame.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val bitmap = imageProxy.toBitmap()
        val rotatedBitmap = rotateBitmap(bitmap, imageProxy.imageInfo.rotationDegrees.toFloat())
        imageProxy.close()

        val croppedImage = extractAndWarpArucoImage(rotatedBitmap, 800, 800)
        if (croppedImage == null) {
            runOnUiThread {
                if (isScanningActive.get() && !isLocked.get()) {
                    tvLiveStatus.text = "מחפש 4 סמני פינות (ArUco)..."
                    tvLiveStatus.setTextColor(Color.YELLOW)
                }
            }
            isProcessingFrame.set(false)
            return
        }

        val inputImage = InputImage.fromBitmap(rotatedBitmap, 0)
        textRecognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val rawText = visionText.text
                val coordsMatch = coordsRegex.find(rawText)
                val hashMatch = hashRegex.find(rawText)

                if (coordsMatch != null && hashMatch != null) {
                    val detectedCoords = coordsMatch.groupValues[1].replace(" ", "")
                    val readHashFromScreen = hashMatch.groupValues[1].uppercase()
                    val calculatedHash = computeShortHash(detectedCoords)

                    if (calculatedHash == readHashFromScreen) {
                        if (isLocked.compareAndSet(false, true)) {
                            isScanningActive.set(false)
                            runOnUiThread {
                                showVerifiedResult(croppedImage, detectedCoords, calculatedHash)
                            }
                        }
                    } else {
                        runOnUiThread {
                            if (isScanningActive.get() && !isLocked.get()) {
                                tvLiveStatus.text = "שגיאת HASH ($readHashFromScreen != $calculatedHash) - מנסה שוב..."
                                tvLiveStatus.setTextColor(Color.rgb(255, 82, 82))
                            }
                        }
                    }
                } else {
                    runOnUiThread {
                        if (isScanningActive.get() && !isLocked.get()) {
                            tvLiveStatus.text = "4 פינות זוהו - קורא נ.צ. ו-HASH..."
                            tvLiveStatus.setTextColor(Color.CYAN)
                        }
                    }
                }
            }
            .addOnCompleteListener {
                isProcessingFrame.set(false)
            }
    }

    private fun showVerifiedResult(image: Bitmap, coords: String, hash: String) {
        ivCroppedResult.setImageBitmap(image)
        tvVerifiedCoords.text = "נ.צ: $coords"
        tvVerifiedHash.text = "HASH: $hash"
        tvStatusBadge.text = "✅ תקין (אימות SHA-256 הושלם)"
        resultContainer.visibility = View.VISIBLE
        fabScanAction.backgroundTintList = ColorStateList.valueOf(Color.rgb(0, 122, 255))
    }

    private fun computeShortHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return hashBytes.joinToString("") { "%02X".format(it) }.take(8)
    }

    private fun extractAndWarpArucoImage(sourceBitmap: Bitmap, outW: Int, outH: Int): Bitmap? {
        val srcMat = Mat()
        Utils.bitmapToMat(sourceBitmap, srcMat)
        val grayMat = Mat()
        Imgproc.cvtColor(srcMat, grayMat, Imgproc.COLOR_RGBA2GRAY)

        val corners = ArrayList<Mat>()
        val ids = Mat()
        arucoDetector.detectMarkers(grayMat, corners, ids)

        if (ids.rows() < 4) {
            srcMat.release(); grayMat.release(); ids.release(); corners.forEach { it.release() }
            return null
        }

        val markerMap = mutableMapOf<Int, Array<Point>>()
        for (i in 0 until ids.rows()) {
            val id = ids.get(i, 0)[0].toInt()
            if (id in 0..3) {
                val cMat = corners[i]
                markerMap[id] = Array(4) { idx -> Point(cMat.get(0, idx)[0], cMat.get(0, idx)[1]) }
            }
        }

        if (markerMap.size < 4) {
            srcMat.release(); grayMat.release(); ids.release(); corners.forEach { it.release() }
            return null
        }

        val srcPoints = MatOfPoint2f(
            markerMap[0]!![2],
            markerMap[1]!![3],
            markerMap[2]!![0],
            markerMap[3]!![1]
        )
        val dstPoints = MatOfPoint2f(
            Point(0.0, 0.0),
            Point(outW.toDouble(), 0.0),
            Point(outW.toDouble(), outH.toDouble()),
            Point(0.0, outH.toDouble())
        )

        val transform = Imgproc.getPerspectiveTransform(srcPoints, dstPoints)
        val warpedMat = Mat()
        Imgproc.warpPerspective(srcMat, warpedMat, transform, Size(outW.toDouble(), outH.toDouble()), Imgproc.INTER_CUBIC)

        val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(warpedMat, result)

        srcPoints.release(); dstPoints.release(); transform.release(); warpedMat.release()
        srcMat.release(); grayMat.release(); ids.release(); corners.forEach { it.release() }
        return result
    }

    private fun rotateBitmap(source: Bitmap, angle: Float): Bitmap {
        if (angle == 0f) return source
        val matrix = Matrix().apply { postRotate(angle) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        textRecognizer.close()
    }
}

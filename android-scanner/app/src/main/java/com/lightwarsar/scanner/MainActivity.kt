package com.lightwarsar.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.Plane
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.max

/**
 * Light Wars AR 2.0 scanner foundation.
 *
 * This first native milestone validates ARCore availability, enables depth when
 * supported, tracks planes, samples confidence-filtered depth point clouds, and
 * exports a portable room-scan JSON file. Full camera-background rendering,
 * multi-frame meshing, and opening classification are subsequent milestones.
 */
class MainActivity : AppCompatActivity() {
    private var session: Session? = null
    private var scanning = false
    private var depthAvailable = false
    private val samples = JSONArray()
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var scanButton: Button
    private lateinit var saveButton: Button
    private var frameCount = 0
    private var planeCount = 0
    private var acceptedPoints = 0
    private var lastSampleFrame = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), CAMERA_REQUEST)
        } else initializeAr()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 32, 28, 32)
            setBackgroundColor(0xFF071016.toInt())
        }
        status = TextView(this).apply {
            text = "LIGHT WARS AR 2.0\nStarting scanner…"
            textSize = 22f
            setTextColor(0xFF72E6D0.toInt())
            gravity = Gravity.CENTER
        }
        detail = TextView(this).apply {
            text = "Preparing ARCore room tracking"
            textSize = 15f
            setTextColor(0xFFE6F0F2.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 28)
        }
        scanButton = Button(this).apply {
            text = "START SCAN"
            isEnabled = false
            setOnClickListener { toggleScan() }
        }
        saveButton = Button(this).apply {
            text = "SAVE SCAN JSON"
            isEnabled = false
            setOnClickListener { saveScan() }
        }
        root.addView(status)
        root.addView(detail)
        root.addView(scanButton)
        root.addView(saveButton)
        setContentView(root)
    }

    private fun initializeAr() {
        try {
            val availability = ArCoreApk.getInstance().checkAvailability(this)
            if (!availability.isSupported) {
                status.text = "ARCORE NOT SUPPORTED"
                detail.text = "This device or Android build does not currently report ARCore support."
                return
            }
            session = Session(this)
            val config = Config(session)
            depthAvailable = session!!.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
            config.depthMode = if (depthAvailable) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
            config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            session!!.configure(config)
            session!!.resume()
            scanning = true
            scanButton.isEnabled = true
            scanButton.text = "STOP SCAN"
            status.text = "SCANNER READY"
            detail.text = "Depth: ${if (depthAvailable) "AVAILABLE" else "NOT AVAILABLE"}\nMove slowly around the room. Keep walls and corners in view.\n\nARCore session initialized. Camera preview renderer is the next integration step."
            scanButton.text = "BEGIN CAPTURE"
            scanning = false
        } catch (e: Exception) {
            status.text = "SCANNER SETUP FAILED"
            detail.text = e.localizedMessage ?: "ARCore could not initialize."
        }
    }

    private fun toggleScan() {
        if (session == null) return
        scanning = !scanning
        if (scanning) {
            samples.clear()
            frameCount = 0
            acceptedPoints = 0
            planeCount = 0
            lastSampleFrame = 0
            scanButton.text = "STOP CAPTURE"
            saveButton.isEnabled = false
            detail.text = "Capture armed. The live AR camera/GL renderer is not wired in this foundation build yet."
        } else {
            scanButton.text = "BEGIN CAPTURE"
            saveButton.isEnabled = samples.length() > 0
            refreshStatus()
        }
    }

    /** Called by the future GL render loop once per ARCore frame. */
    private fun consumeFrame() {
        val ar = session ?: return
        try {
            val frame = ar.update()
            if (frame.camera.trackingState != TrackingState.TRACKING) return
            frameCount++
            val planes = ar.getAllTrackables(Plane::class.java)
                .count { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null }
            planeCount = max(planeCount, planes)
            if (scanning && depthAvailable && frameCount - lastSampleFrame >= 4) {
                lastSampleFrame = frameCount
                frame.acquirePointCloud().use { cloud ->
                    val points = cloud.points
                    while (points.remaining() >= 4) {
                        val x = points.get()
                        val y = points.get()
                        val z = points.get()
                        val confidence = points.get()
                        if (confidence >= 0.55f) {
                            val world = FloatArray(3)
                            frame.camera.pose.transformPoint(floatArrayOf(x, y, z), 0, world, 0)
                            samples.put(JSONObject()
                                .put("x", world[0].toDouble())
                                .put("y", world[1].toDouble())
                                .put("z", world[2].toDouble())
                                .put("confidence", confidence.toDouble()))
                            acceptedPoints++
                        }
                    }
                }
                runOnUiThread { refreshStatus() }
            }
        } catch (_: Exception) {
            // Frames can be temporarily unavailable during camera/session transitions.
        }
    }

    private fun refreshStatus() {
        val depthText = if (depthAvailable) "Depth enabled" else "Depth unavailable — plane-only mode"
        status.text = "LIGHT WARS AR 2.0"
        detail.text = String.format(
            Locale.US,
            "%s\nFrames: %d   Planes: %d\nAccepted depth points: %d\n\nCoverage is not yet measured. Do not treat this capture as a completed room model.",
            depthText, frameCount, planeCount, acceptedPoints
        )
    }

    private fun saveScan() {
        val output = JSONObject()
            .put("format", "light-wars-room-scan")
            .put("version", 2)
            .put("createdAt", System.currentTimeMillis())
            .put("depthAvailable", depthAvailable)
            .put("trackedPlaneCount", planeCount)
            .put("points", samples)
        try {
            val file = File(getExternalFilesDir(null), "light-wars-room-scan-v2.json")
            file.writeText(output.toString())
            detail.text = "Saved ${samples.length()} points to:\n${file.absolutePath}"
        } catch (e: Exception) {
            detail.text = "Save failed: ${e.localizedMessage}"
        }
    }

    override fun onResume() {
        super.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            if (session == null) initializeAr()
        }
    }

    override fun onPause() {
        super.onPause()
        try { session?.pause() } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        session?.close()
        session = null
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_REQUEST && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) initializeAr()
        else detail.text = "Camera permission is required for room scanning."
    }

    companion object { private const val CAMERA_REQUEST = 4102 }
}

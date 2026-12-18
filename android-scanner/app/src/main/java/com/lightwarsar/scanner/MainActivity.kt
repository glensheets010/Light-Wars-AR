package com.lightwarsar.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.opengl.GLSurfaceView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import org.json.JSONObject
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private var session: Session? = null
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: CameraRenderer
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var scanButton: Button
    private lateinit var saveButton: Button
    private var depthAvailable = false
    private var installRequested = false
    private var capturing = false
    private var frames = 0
    private var planes = 0
    private var points = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), CAMERA_REQUEST)
        } else initializeAr()
    }

    private fun buildUi() {
        glView = GLSurfaceView(this).apply { setEGLContextClientVersion(2); preserveEGLContextOnPause = true }
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            setPadding(18,18,18,24)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16,14,16,14)
            setBackgroundColor(0xDD071016.toInt())
        }
        status = TextView(this).apply {
            text = "LIGHT WARS AR 2.0"; textSize = 20f; setTextColor(0xFF72E6D0.toInt())
        }
        detail = TextView(this).apply {
            text = "Starting AR scanner…"; textSize = 14f; setTextColor(0xFFFFFFFF.toInt()); setPadding(0,8,0,12)
        }
        scanButton = Button(this).apply {
            text = "START ROOM SCAN"; isEnabled = false; setOnClickListener { toggleCapture() }
        }
        saveButton = Button(this).apply {
            text = "SAVE SCAN DATA"; isEnabled = false; setOnClickListener { saveScan() }
        }
        panel.addView(status); panel.addView(detail); panel.addView(scanButton); panel.addView(saveButton)
        overlay.addView(panel)
        val root = FrameLayout(this)
        root.addView(glView, FrameLayout.LayoutParams(-1,-1))
        root.addView(overlay, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        setContentView(root)
    }

    private fun initializeAr() {
        try {
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    status.text = "ARCORE INSTALLING"
                    detail.text = "Google Play Services for AR is being installed or updated. Return here when it finishes."
                    return
                }
                ArCoreApk.InstallStatus.INSTALLED -> installRequested = true
            }
            val ar = Session(this)
            depthAvailable = ar.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
            val config = Config(ar).apply {
                depthMode = if (depthAvailable) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
                planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            }
            ar.configure(config)
            session = ar
            renderer = CameraRenderer({ session }) { f,p,n,d ->
                runOnUiThread {
                    frames=f; planes=p; points=n
                    detail.text = String.format(Locale.US,
                        "%s • %s\nTracked frames: %d    Surfaces: %d\n3D scan points: %d\n\nMove slowly around the room and sweep walls, corners and floor.",
                        if(d) "DEPTH ACTIVE" else "PLANE TRACKING ONLY",
                        if(capturing) "CAPTURING" else "READY", frames, planes, points)
                    saveButton.isEnabled = points > 0
                }
            }
            renderer.setDepthAvailable(depthAvailable)
            glView.setRenderer(renderer)
            glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            ar.resume()
            glView.onResume()
            scanButton.isEnabled = true
            status.text = "CAMERA TRACKING READY"
            detail.text = if(depthAvailable) "Depth is supported. Tap START ROOM SCAN and slowly walk around the room."
                else "Depth API unavailable. Plane tracking is active; point-cloud capture requires depth."
        } catch(e: Exception) {
            status.text = "ARCORE SETUP NEEDS ATTENTION"
            detail.text = (e.localizedMessage ?: e.javaClass.simpleName) + "\nCheck Google Play Services for AR and try again."
        }
    }

    private fun toggleCapture() {
        capturing = !capturing
        if (capturing) renderer.clearCapture()
        renderer.setCapturing(capturing)
        scanButton.text = if(capturing) "STOP ROOM SCAN" else "START ROOM SCAN"
        if (!capturing) saveButton.isEnabled = points > 0
        detail.text = if(capturing) "Scanning… Move slowly around the room and keep surfaces in view."
            else "Capture paused. $points points collected across $planes tracked surfaces."
    }

    private fun saveScan() {
        val data = JSONObject()
            .put("format","light-wars-room-scan")
            .put("version","2.0-test")
            .put("createdAt",System.currentTimeMillis())
            .put("depthAvailable",depthAvailable)
            .put("trackedFrames",frames)
            .put("trackedSurfaces",planes)
            .put("pointCount",points)
            .put("note","Point-cloud preview build; full room mesh and door/window suggestions are not included.")
            .put("points",renderer.exportPoints())
        try {
            val file = File(getExternalFilesDir(null), "light-wars-room-scan-v2.json")
            file.writeText(data.toString())
            detail.text = "Saved scan data to:\n${file.absolutePath}"
        } catch(e: Exception) { detail.text = "Save failed: ${e.localizedMessage}" }
    }

    override fun onResume() {
        super.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            if (session == null) initializeAr() else try { session?.resume(); glView.onResume() } catch(_: Exception) {}
        }
    }

    override fun onPause() {
        super.onPause()
        try { glView.onPause(); session?.pause() } catch(_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        session?.close()
        session = null
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_REQUEST && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) initializeAr()
        else detail.text = "Camera permission is required to scan a room."
    }

    companion object { private const val CAMERA_REQUEST = 4102 }
}

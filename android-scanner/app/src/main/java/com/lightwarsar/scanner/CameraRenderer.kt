package com.lightwarsar.scanner

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import org.json.JSONArray
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class CameraRenderer(
    private val sessionProvider: () -> Session?,
    private val onStats: (Int, Int, Int, Boolean) -> Unit
) : GLSurfaceView.Renderer {
    private var textureId = -1
    private var cameraProgram = 0
    private var pointProgram = 0
    private var frameCount = 0
    private var pointCount = 0
    private var planeCount = 0
    private var depthSupported = false
    fun setDepthAvailable(value: Boolean) { depthSupported = value }
    fun exportPoints(): JSONArray = synchronized(samples) { JSONArray().also { out -> samples.forEach { p -> out.put(JSONArray().put(p[0].toDouble()).put(p[1].toDouble()).put(p[2].toDouble())) } } }
    private var lastUiFrame = 0
    private var surfaceWidth = 1
    private var surfaceHeight = 1
    private val capture = AtomicBoolean(false)
    private val reset = AtomicBoolean(false)
    private val samples = mutableListOf<FloatArray>()
    private val vertices = ByteBuffer.allocateDirect(120000 * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val view = FloatArray(16)
    private val projection = FloatArray(16)
    private val vp = FloatArray(16)
    private val cameraVertices = floatBuffer(floatArrayOf(-1f,-1f, 1f,-1f, -1f,1f, 1f,1f))
    private val cameraUv = floatBuffer(floatArrayOf(0f,1f, 1f,1f, 0f,0f, 1f,0f))
    private val transformedUv = floatBuffer(FloatArray(8))
    private var cameraTexture = -1

    fun setCapturing(value: Boolean) { capture.set(value) }
    fun clearCapture() { reset.set(true) }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f,0f,0f,1f)
        textureId = createExternalTexture()
        cameraProgram = program(CAMERA_VERTEX, CAMERA_FRAGMENT)
        pointProgram = program(POINT_VERTEX, POINT_FRAGMENT)
        sessionProvider()?.setCameraTextureNames(intArrayOf(textureId))
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth=width; surfaceHeight=height
        GLES20.glViewport(0,0,width,height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val session = sessionProvider() ?: return
        try {
            session.setDisplayGeometry(android.view.Surface.ROTATION_0,surfaceWidth,surfaceHeight)
            val frame = session.update()
            if (reset.getAndSet(false)) { synchronized(samples) { samples.clear() }; pointCount = 0 }
            drawCamera(frame)
            val camera = frame.camera
            if (camera.trackingState == TrackingState.TRACKING) {
                frameCount++
                val planes = session.getAllTrackables(com.google.ar.core.Plane::class.java)
                    .count { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null }
                planeCount = planes
                camera.getViewMatrix(view,0)
                camera.getProjectionMatrix(projection,0,0.1f,30f)
                android.opengl.Matrix.multiplyMM(vp,0,projection,0,view,0)
                if (capture.get() && frameCount % 3 == 0 && depthSupported) samplePoints(frame)
                drawPoints()
                if (frameCount - lastUiFrame >= 15) {
                    lastUiFrame = frameCount
                    onStats(frameCount,planeCount,pointCount,depthSupported)
                }
            }
        } catch (_: Exception) { }
    }

    private fun drawCamera(frame: Frame) {
        if (cameraTexture < 0) cameraTexture = textureId
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(cameraProgram)
        val pos = GLES20.glGetAttribLocation(cameraProgram,"aPosition")
        val uv = GLES20.glGetAttribLocation(cameraProgram,"aTexCoord")
        cameraVertices.position(0); GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos,2,GLES20.GL_FLOAT,false,0,cameraVertices)
        frame.transformDisplayUvCoords(cameraUv,transformedUv)
        transformedUv.position(0); GLES20.glEnableVertexAttribArray(uv)
        GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,0,transformedUv)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,textureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(cameraProgram,"sTexture"),0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4)
        GLES20.glDisableVertexAttribArray(pos); GLES20.glDisableVertexAttribArray(uv)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun samplePoints(frame: Frame) {
        try {
            frame.acquirePointCloud().use { cloud ->
                val p=cloud.points
                val pose=frame.camera.pose
                val local=FloatArray(3); val world=FloatArray(3)
                while(p.remaining()>=4) {
                    local[0]=p.get(); local[1]=p.get(); local[2]=p.get()
                    val confidence=p.get()
                    if(confidence>=0.55f) {
                        pose.transformPoint(local,0,world,0)
                        synchronized(samples) {
                            if(samples.size<40000) samples.add(floatArrayOf(world[0],world[1],world[2]))
                        }
                    }
                }
                pointCount=synchronized(samples){samples.size}
            }
        } catch (_: Exception) { }
    }

    private fun drawPoints() {
        synchronized(samples) {
            if(samples.isEmpty()) return
            vertices.clear()
            samples.forEach { vertices.put(it[0]).put(it[1]).put(it[2]) }
            vertices.position(0)
            GLES20.glUseProgram(pointProgram)
            val pos=GLES20.glGetAttribLocation(pointProgram,"aPosition")
            GLES20.glEnableVertexAttribArray(pos)
            GLES20.glVertexAttribPointer(pos,3,GLES20.GL_FLOAT,false,0,vertices)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pointProgram,"uMvp"),1,false,vp,0)
            GLES20.glUniform4f(GLES20.glGetUniformLocation(pointProgram,"uColor"),0.35f,1f,0.78f,1f)
            GLES20.glDrawArrays(GLES20.GL_POINTS,0,samples.size)
            GLES20.glDisableVertexAttribArray(pos)
        }
    }

    private fun createExternalTexture(): Int {
        val ids=IntArray(1); GLES20.glGenTextures(1,ids,0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,ids[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun program(v:String,f:String):Int {
        val vs=shader(GLES20.GL_VERTEX_SHADER,v); val fs=shader(GLES20.GL_FRAGMENT_SHADER,f)
        return GLES20.glCreateProgram().also { GLES20.glAttachShader(it,vs); GLES20.glAttachShader(it,fs); GLES20.glLinkProgram(it) }
    }
    private fun shader(type:Int,source:String):Int = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it,source); GLES20.glCompileShader(it) }
    private fun floatBuffer(a:FloatArray):FloatBuffer = ByteBuffer.allocateDirect(a.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    companion object {
        private const val CAMERA_VERTEX="attribute vec4 aPosition; attribute vec2 aTexCoord; varying vec2 vTexCoord; void main(){gl_Position=aPosition;vTexCoord=aTexCoord;}"
        private const val CAMERA_FRAGMENT="#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES sTexture; varying vec2 vTexCoord; void main(){gl_FragColor=texture2D(sTexture,vTexCoord);}"
        private const val POINT_VERTEX="attribute vec4 aPosition; uniform mat4 uMvp; void main(){gl_Position=uMvp*aPosition;gl_PointSize=4.0;}"
        private const val POINT_FRAGMENT="precision mediump float; uniform vec4 uColor; void main(){gl_FragColor=uColor;}"
    }
}

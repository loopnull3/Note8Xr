package dev.note8vr.render

import android.opengl.GLSurfaceView
import dev.note8vr.XrRuntime
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** GLSurfaceView callbacks; all work is done by [XrRuntime] on the GL thread. */
class VrRenderer(private val runtime: XrRuntime) : GLSurfaceView.Renderer {
    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = runtime.onSurfaceCreated()
    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) = runtime.onSurfaceChanged(width, height)
    override fun onDrawFrame(gl: GL10?) = runtime.onDrawFrame()
}

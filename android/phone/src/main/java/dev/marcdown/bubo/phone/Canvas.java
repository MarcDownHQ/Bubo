package dev.marcdown.bubo.phone;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Fits a playing picture into the encoder's frame, and draws it again while nothing moves. */
final class Canvas {
    private static final int RECORDABLE = 0x3142, STILL_MS = 80;
    private static final long NEAR_NS = 100_000_000, LEAST_GAP_NS = 12_000_000;
    private static final String VERTEX = "attribute vec4 at; uniform mat4 turn; varying vec2 spot;"
        + "void main() { gl_Position = at; spot = (turn * vec4(at.xy * .5 + .5, 0., 1.)).xy; }";
    private static final String FRAGMENT = "#extension GL_OES_EGL_image_external : require\n"
        + "precision mediump float; varying vec2 spot; uniform samplerExternalOES picture;"
        + "void main() { gl_FragColor = texture2D(picture, spot); }";
    private static final FloatBuffer CORNERS = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1});

    private final HandlerThread thread = new HandlerThread("canvas");
    private final Handler handler;
    private final Surface target;
    private final int width, height;
    private final float[] turn = new float[16];
    private final Runnable still = () -> draw(System.nanoTime());
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface window = EGL14.EGL_NO_SURFACE;
    private SurfaceTexture texture;
    private Surface surface;
    private int turnAt;
    private int[] frame;
    private long last;

    Canvas(Surface target, int width, int height) {
        this.target = target;
        this.width = width;
        this.height = height;
        frame = new int[]{0, 0, width, height};
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    /** Where to play the picture. */
    Surface open() throws InterruptedException {
        java.util.concurrent.CountDownLatch opened = new java.util.concurrent.CountDownLatch(1);
        handler.post(() -> {
            try { begin(); } finally { opened.countDown(); }
        });
        opened.await();
        if (surface == null) throw new IllegalStateException("No graphics");
        return surface;
    }

    private void begin() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        EGL14.eglInitialize(display, new int[1], 0, new int[1], 0);
        EGLConfig[] configs = new EGLConfig[1];
        EGL14.eglChooseConfig(display, new int[]{EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, RECORDABLE, 1, EGL14.EGL_NONE}, 0, configs, 0, 1, new int[1], 0);
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        window = EGL14.eglCreateWindowSurface(display, configs[0], target, new int[]{EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(display, window, window, context)) return;
        int program = GLES20.glCreateProgram();
        for (int kind : new int[]{GLES20.GL_VERTEX_SHADER, GLES20.GL_FRAGMENT_SHADER}) {
            int shader = GLES20.glCreateShader(kind);
            GLES20.glShaderSource(shader, kind == GLES20.GL_VERTEX_SHADER ? VERTEX : FRAGMENT);
            GLES20.glCompileShader(shader);
            GLES20.glAttachShader(program, shader);
        }
        GLES20.glLinkProgram(program);
        GLES20.glUseProgram(program);
        turnAt = GLES20.glGetUniformLocation(program, "turn");
        int at = GLES20.glGetAttribLocation(program, "at");
        GLES20.glEnableVertexAttribArray(at);
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, CORNERS.position(0));
        int[] names = new int[1];
        GLES20.glGenTextures(1, names, 0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, names[0]);
        for (int filter : new int[]{GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER})
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, filter, GLES20.GL_LINEAR);
        texture = new SurfaceTexture(names[0]);
        texture.setOnFrameAvailableListener(ignored -> next(), handler);
        surface = new Surface(texture);
        draw(System.nanoTime());
    }

    private void next() {
        texture.updateTexImage();
        texture.getTransformMatrix(turn);
        long now = System.nanoTime(), due = texture.getTimestamp();
        if (Math.abs(due - now) > NEAR_NS) due = now;
        if (due - last >= LEAST_GAP_NS) draw(due);
    }

    private void draw(long time) {
        handler.removeCallbacks(still);
        handler.postDelayed(still, STILL_MS);
        if (time <= last) return;
        last = time;
        GLES20.glViewport(0, 0, width, height);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glViewport(frame[0], frame[1], frame[2], frame[3]);
        GLES20.glUniformMatrix4fv(turnAt, 1, false, turn, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        EGLExt.eglPresentationTimeANDROID(display, window, time);
        EGL14.eglSwapBuffers(display, window);
    }

    void size(int across, int down) { handler.post(() -> frame = fit(across, down, width, height)); }

    /** The largest centred box with the picture's shape. */
    static int[] fit(int across, int down, int width, int height) {
        if (across <= 0 || down <= 0) return new int[]{0, 0, width, height};
        int w = (int) Math.min(width, Math.round((double) height * across / down));
        int h = (int) Math.min(height, Math.round((double) width * down / across));
        return new int[]{(width - w) / 2, (height - h) / 2, w, h};
    }

    void close() {
        handler.post(() -> {
            handler.removeCallbacks(still);
            if (texture != null) {
                surface.release();
                texture.release();
            }
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(display, window);
            EGL14.eglDestroyContext(display, context);
            EGL14.eglTerminate(display);
        });
        thread.quitSafely();
    }

    void join() throws InterruptedException { thread.join(); }
}

package lab;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import androidx.media3.common.C;
import androidx.media3.common.util.MediaFormatUtil;
import androidx.media3.muxer.BufferInfo;
import androidx.media3.muxer.FragmentedMp4Muxer;
import androidx.media3.muxer.MuxerException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;

@androidx.media3.common.util.UnstableApi
public final class ShareService extends Service {
    static final String CONSENT = "consent", AUDIO_UID = "uid", STOP = "stop";
    static volatile String status = "";
    private static final String TAG = "ElementShare";
    private static final int WIDTH = 1920, HEIGHT = 1080, RATE = 48000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private final Socket socket = new Socket();
    private MediaProjection projection;
    private VirtualDisplay display;
    private Surface input;
    private MediaCodec video, audio;
    private AudioRecord record;
    private FragmentedMp4Muxer mux;
    private int videoTrack = -1, audioTrack = -1, frames, packets;
    private int volume = -1;
    private volatile boolean running;
    private boolean finished;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || STOP.equals(intent.getAction())) {
            finish("Sharing stopped.");
            return START_NOT_STICKY;
        }
        if (projection != null) return START_NOT_STICKY;
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("share", "App sharing", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, ShareService.class).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, "share").setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("Sharing an app with the TV")
            .addAction(new Notification.Action.Builder((Icon) null, "Stop", stop).build()).build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        projection = getSystemService(MediaProjectionManager.class)
            .getMediaProjection(Activity.RESULT_OK, intent.getParcelableExtra(CONSENT));
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { finish("Android ended the sharing. This happens when the app closes or the phone locks."); }
            @Override public void onCapturedContentResize(int w, int h) { Log.i(TAG, "content=" + w + "x" + h); }
            @Override public void onCapturedContentVisibilityChanged(boolean visible) { Log.i(TAG, "visible=" + visible); }
        }, main);
        running = true;
        status = "Connecting to the TV";
        int uid = intent.getIntExtra(AUDIO_UID, -1);
        new Thread(() -> open(uid)).start();
        return START_NOT_STICKY;
    }

    private void open(int uid) {
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", 18765), 3000);
            synchronized (lock) {
                if (!running) return;
                mux = new FragmentedMp4Muxer.Builder(Channels.newChannel(socket.getOutputStream()))
                    .setFragmentDurationMs(250).setSampleCopyingEnabled(true).build();
                startAudio(uid);
                startVideo();
            }
            status = "Sharing";
            new Thread(() -> guard(this::pumpAudio)).start();
            guard(this::drainVideo);
        } catch (Exception e) {
            Log.w(TAG, "Start failed", e);
            finish("The TV is not reachable.");
        }
    }

    private void startVideo() throws IOException {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, 30);
        format.setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, .5f);
        format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
        video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        video.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        input = video.createInputSurface();
        video.start();
        display = projection.createVirtualDisplay("Element Lab", WIDTH, HEIGHT, getResources().getConfiguration().densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, main);
        Log.i(TAG, "videoEncoder=" + video.getName() + " hardware=" + video.getCodecInfo().isHardwareAccelerated());
    }

    private void startAudio(int uid) throws IOException {
        AudioPlaybackCaptureConfiguration.Builder source = new AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA);
        if (uid >= 0) source.addMatchingUid(uid);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw new IOException("Audio permission missing");
        record = new AudioRecord.Builder().setAudioPlaybackCaptureConfig(source.build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
            .setBufferSizeInBytes(RATE).build();
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 192_000);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        audio.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        audio.start();
        record.startRecording();
        AudioManager manager = getSystemService(AudioManager.class);
        volume = manager.getStreamVolume(AudioManager.STREAM_MUSIC);
        manager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
        Log.i(TAG, "audioUid=" + uid);
    }

    private void pumpAudio() throws IOException, MuxerException {
        long start = System.nanoTime() / 1000, samples = 0;
        while (running) {
            int index = audio.dequeueInputBuffer(20_000);
            if (index >= 0) {
                ByteBuffer buffer = audio.getInputBuffer(index);
                int size = record.read(buffer, Math.min(buffer.capacity(), 4096));
                if (size < 0) throw new IOException("Audio capture ended");
                audio.queueInputBuffer(index, 0, size, start + samples * 1_000_000 / RATE, 0);
                samples += size / 4;
            }
            drainOnce(audio, false, 0);
        }
    }

    private void drainVideo() throws IOException, MuxerException {
        int idle = 0;
        while (running) {
            idle = drainOnce(video, true, 100_000) ? 0 : idle + 1;
            // A still screen produces no frames, and the muxer only flushes on video frames.
            if (idle > 0 && idle % 3 == 0) {
                display.setSurface(null);
                display.setSurface(input);
            }
        }
    }

    private boolean drainOnce(MediaCodec codec, boolean isVideo, long wait) throws IOException, MuxerException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int index = codec.dequeueOutputBuffer(info, wait);
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            synchronized (lock) {
                int track = mux.addTrack(MediaFormatUtil.createFormatFromMediaFormat(codec.getOutputFormat()));
                if (isVideo) videoTrack = track; else audioTrack = track;
            }
        } else if (index >= 0) {
            synchronized (lock) {
                boolean ready = videoTrack >= 0 && audioTrack >= 0;
                if (ready && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    ByteBuffer data = codec.getOutputBuffer(index);
                    data.position(info.offset).limit(info.offset + info.size);
                    int key = isVideo && (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0 ? 0 : C.BUFFER_FLAG_KEY_FRAME;
                    if (!isVideo || key != 0 || frames > 0) {
                        mux.writeSampleData(isVideo ? videoTrack : audioTrack, data,
                            new BufferInfo(info.presentationTimeUs, info.size, key));
                        if (isVideo) frames++; else packets++;
                    }
                }
            }
            codec.releaseOutputBuffer(index, false);
        }
        return index >= 0;
    }

    private interface Work { void run() throws Exception; }

    private void guard(Work work) {
        try {
            work.run();
        } catch (Exception e) {
            if (running) {
                Log.w(TAG, "Sharing failed", e);
                finish("The connection to the TV was lost.");
            }
        }
    }

    private void finish(String message) {
        running = false;
        main.post(() -> {
            if (finished) return;
            finished = true;
            status = message;
            Log.i(TAG, "finished frames=" + frames + " audioPackets=" + packets + " reason=" + message);
            if (volume >= 0) getSystemService(AudioManager.class).setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
            if (projection != null) projection.stop();
            stopForeground(STOP_FOREGROUND_REMOVE);
            new Thread(this::release).start();
        });
    }

    private void release() {
        try { Thread.sleep(300); } catch (InterruptedException ignored) {}
        synchronized (lock) {
            if (display != null) display.release();
            if (record != null) record.release();
            if (video != null) video.release();
            if (audio != null) audio.release();
            try { socket.close(); } catch (IOException ignored) {}
        }
        stopSelf();
    }
}

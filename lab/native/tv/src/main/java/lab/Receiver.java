package lab;

import android.app.Activity;
import org.elementlab.tv.BuildConfig;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.audio.AudioCapabilities;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.TeeAudioProcessor;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.mp4.FragmentedMp4Extractor;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

@androidx.media3.common.util.UnstableApi
public final class Receiver extends Activity {
    private static final String TAG = "ElementReceiver";
    private Button button;
    private SurfaceView surface;
    private ExoPlayer player;
    private LocalServerSocket server;
    private LocalSocket connection;
    private long started;
    private Meter meter;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        surface = new SurfaceView(this);
        root.addView(surface);
        button = new Button(this);
        button.setText(prompt());
        button.setOnClickListener(v -> {
            if (server != null || player != null) reset("Allow another test");
            else if (BuildConfig.DIRECT) play(new Direct());
            else listen();
        });
        root.addView(button, new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        setContentView(root);
        button.requestFocus();
    }

    private String prompt() {
        return BuildConfig.DIRECT ? "Play paired Linux stream" : "Allow one USB test stream";
    }

    private void listen() {
        try {
            server = new LocalServerSocket("element-lab-mp4");
        } catch (IOException e) {
            reset("Socket unavailable. Retry");
            return;
        }
        LocalServerSocket pending = server;
        button.setText("Waiting for test stream. Cancel");
        Log.i(TAG, "Listening");
        new Thread(() -> {
            try {
                LocalSocket socket = pending.accept();
                int uid = socket.getPeerCredentials().getUid();
                Log.i(TAG, "Local peer UID " + uid);
                if (uid != 0 && uid != 2000) {
                    socket.close();
                    throw new IOException("ADB required");
                }
                socket.setSoTimeout(10000);
                runOnUiThread(() -> {
                    if (pending == server) {
                        connection = socket;
                        play(new Pipe(socket));
                    }
                    else close(socket);
                });
            } catch (IOException e) {
                runOnUiThread(() -> {
                    if (pending == server) reset("USB input unavailable. Retry");
                });
            }
        }).start();
    }

    private void play(DataSource source) {
        close(server);
        server = null;
        started = SystemClock.elapsedRealtime();
        meter = new Meter();
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this) {
            @Override protected AudioSink buildAudioSink(Context context, boolean floating, boolean params) {
                return new DefaultAudioSink.Builder()
                    .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                    .setAudioProcessors(new AudioProcessor[]{new TeeAudioProcessor(meter)})
                    .build();
            }
        };
        player = new ExoPlayer.Builder(this,renderers)
            .setLoadControl(new DefaultLoadControl.Builder().setBufferDurationsMs(5000,50000,250,500).build())
            .build();
        player.setVideoSurfaceView(surface);
        player.setVolume(0.12f);
        player.addListener(new Player.Listener() {
            @Override public void onRenderedFirstFrame() {
                button.setVisibility(Button.GONE);
                Log.i(TAG, "firstFrameMs=" + (SystemClock.elapsedRealtime()-started));
            }
            @Override public void onTracksChanged(Tracks tracks) {
                for (Tracks.Group group : tracks.getGroups())
                    Log.i(TAG, "track " + Format.toLogString(group.getTrackFormat(0))
                        + " support=" + group.getTrackSupport(0) + " selected=" + group.isSelected());
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) reset("Playback ended. Allow another test");
            }
            @Override public void onPlayerError(PlaybackException e) {
                Log.e(TAG, e.getErrorCodeName(), e);
                reset("Cannot play this stream. Retry");
            }
        });
        player.setMediaSource(new ProgressiveMediaSource.Factory(() -> source,
                () -> new FragmentedMp4Extractor[]{new FragmentedMp4Extractor()})
            .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(0))
            .createMediaSource(MediaItem.fromUri(Pipe.ID)));
        player.prepare();
        player.play();
        button.setText("Loading. Cancel");
    }

    private void reset(String message) {
        close(server);
        server = null;
        close(connection);
        connection = null;
        if (player != null) {
            DecoderCounters counters = player.getVideoDecoderCounters();
            if (counters != null) {
                counters.ensureUpdated();
                Log.i(TAG, "video=" + player.getVideoSize().width + "x" + player.getVideoSize().height
                    + " rendered=" + counters.renderedOutputBufferCount + " dropped=" + counters.droppedBufferCount
                    + " positionMs=" + player.getCurrentPosition() + " windows=" + meter.windows
                    + " tone440=" + meter.selected + " tone1200=" + meter.other);
            }
            player.release();
            player = null;
        }
        button.setText(message);
        button.setVisibility(Button.VISIBLE);
        button.requestFocus();
    }

    private static void close(java.io.Closeable stream) {
        if (stream != null) try { stream.close(); } catch (IOException ignored) {}
    }

    @Override protected void onStop() {
        reset(prompt());
        super.onStop();
    }

    private final class Direct implements DataSource {
        private HttpsURLConnection request;
        private InputStream media;
        @Override public long open(DataSpec spec) throws IOException {
            if (request != null || spec.position != 0) throw new IOException("Stream is sequential");
            request = (HttpsURLConnection) new URL("https://10.0.2.2:18766/media").openConnection();
            request.setConnectTimeout(4000);
            request.setReadTimeout(7000);
            request.setInstanceFollowRedirects(false);
            request.setUseCaches(false);
            try (BufferedReader code = new BufferedReader(new InputStreamReader(
                    getAssets().open("approval"), java.nio.charset.StandardCharsets.US_ASCII))) {
                String token = code.readLine();
                if (token == null || !token.matches("[0-9a-f]{64}")) throw new IOException("Invalid approval");
                request.setRequestProperty("X-Lab-Code", token);
            }
            if (request.getResponseCode() != 200) throw new IOException("Sender refused playback");
            media = request.getInputStream();
            return C.LENGTH_UNSET;
        }
        @Override public int read(byte[] b, int offset, int length) throws IOException {
            return media.read(b,offset,length);
        }
        @Override public Uri getUri() { return Pipe.ID; }
        @Override public void close() {
            Receiver.close(media);
            if (request != null) request.disconnect();
        }
        @Override public void addTransferListener(TransferListener listener) {}
    }

    private static final class Pipe implements DataSource {
        static final Uri ID = Uri.parse("lab:/stream.mp4");
        private final LocalSocket socket;
        private InputStream in;
        Pipe(LocalSocket socket) { this.socket = socket; }
        @Override public long open(DataSpec spec) throws IOException {
            if (in != null || spec.position != 0) throw new IOException("Stream is sequential");
            in = socket.getInputStream();
            return C.LENGTH_UNSET;
        }
        @Override public int read(byte[] b, int offset, int length) throws IOException {
            return in.read(b,offset,length);
        }
        @Override public Uri getUri() { return ID; }
        @Override public void close() throws IOException { socket.close(); }
        @Override public void addTransferListener(TransferListener listener) {}
    }

    private static final class Meter implements TeeAudioProcessor.AudioBufferSink {
        volatile int windows, selected, other;
        private int rate, channels, count;
        private double x, y, a, b;
        @Override public void flush(int hz, int channelCount, int encoding) {
            Log.i(TAG, "pcm hz=" + hz + " channels=" + channelCount + " encoding=" + encoding);
            rate = encoding == C.ENCODING_PCM_16BIT ? hz : 0;
            channels = channelCount;
            count = 0;
            x = y = a = b = 0;
        }
        @Override public void handleBuffer(ByteBuffer data) {
            if (rate == 0) return;
            data.order(ByteOrder.LITTLE_ENDIAN);
            while (data.remaining() >= 2 * channels) {
                double sample = data.getShort(data.position());
                data.position(data.position() + 2 * channels);
                double t = 2 * Math.PI * count / rate;
                x += sample * Math.cos(440*t);
                y += sample * Math.sin(440*t);
                a += sample * Math.cos(1200*t);
                b += sample * Math.sin(1200*t);
                if (++count == rate / 20) {
                    double main = Math.hypot(x,y) / count;
                    double alt = Math.hypot(a,b) / count;
                    windows++;
                    if (main > 100 && main > alt * 10) selected++;
                    if (alt > 100) other++;
                    count = 0;
                    x = y = a = b = 0;
                }
            }
        }
    }
}

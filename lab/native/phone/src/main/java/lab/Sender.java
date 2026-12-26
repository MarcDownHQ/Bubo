package lab;

import android.app.Activity;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.util.MediaFormatUtil;
import androidx.media3.muxer.BufferInfo;
import androidx.media3.muxer.FragmentedMp4Muxer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;

@androidx.media3.common.util.UnstableApi
public final class Sender extends Activity {
    private static final String TAG = "ElementSender";
    private TextView status;
    private Button cast;
    private Uri selected;
    private volatile Socket active;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(48,48,48,48);
        status = new TextView(this);
        status.setTextSize(20);
        root.addView(status);
        Button pick = new Button(this);
        pick.setText("Choose test video");
        pick.setOnClickListener(v -> {
            if (active == null) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("video/mp4"),1);
        });
        root.addView(pick);
        cast = new Button(this);
        cast.setOnClickListener(v -> {
            if (active != null) cancel();
            else if (selected != null) start(selected);
        });
        root.addView(cast);
        Button share = new Button(this);
        share.setText("Share an app instead");
        share.setOnClickListener(v -> startActivity(new Intent(this,Share.class)));
        root.addView(share);
        setContentView(root);
        Intent intent = getIntent();
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Object value = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            boolean single = intent.getClipData() == null || intent.getClipData().getItemCount() == 1;
            select(single && value instanceof Uri ? (Uri) value : null);
        } else {
            ready("USB lab only. Use generated test clips.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request == 1 && result == RESULT_OK && data != null) select(data.getData());
    }

    private void select(Uri uri) {
        selected = uri != null && "content".equals(uri.getScheme()) ? uri : null;
        Log.i(TAG, "action=" + getIntent().getAction() + " contentGrantCandidate=" + (selected != null));
        ready(selected == null ? "Share a single readable video, not a link."
            : "USB lab only. Send the first video and first audio from this test clip?");
    }

    private void ready(String message) {
        status.setText(message);
        cast.setEnabled(selected != null);
        cast.setText("Send to test TV");
    }

    private void start(Uri uri) {
        Socket socket = new Socket();
        active = socket;
        status.setText("Reading selected tracks");
        cast.setText("Cancel transfer");
        new Thread(() -> {
            String result;
            try (socket; AssetFileDescriptor input = getContentResolver().openAssetFileDescriptor(uri,"r")) {
                if (input == null) throw new IOException("Missing grant");
                transfer(input,socket);
                result = "Transfer complete. Check playback on the TV.";
            } catch (UnsupportedOperationException e) {
                result = e.getMessage();
            } catch (Exception e) {
                Log.w(TAG, "Transfer failed " + e.getClass().getSimpleName());
                result = "Check file access, USB forwarding and receiver approval.";
            }
            String message = result;
            runOnUiThread(() -> {
                if (active == socket) {
                    active = null;
                    ready(message);
                }
            });
        }).start();
    }

    private void transfer(AssetFileDescriptor file, Socket socket) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file);
            if (extractor.getDrmInitData() != null)
                throw new UnsupportedOperationException("Protected media is unsupported.");
            int video = first(extractor,"video/");
            int audio = first(extractor,"audio/");
            Format v = format(extractor,video,"video/avc");
            Format a = format(extractor,audio,"audio/mp4a-latm");
            Log.i(TAG,"tracks=" + extractor.getTrackCount() + " video=" + video + " audio=" + audio);
            extractor.selectTrack(video);
            extractor.selectTrack(audio);
            socket.connect(new InetSocketAddress("127.0.0.1",18765),3000);
            try (FragmentedMp4Muxer mux = new FragmentedMp4Muxer.Builder(Channels.newChannel(socket.getOutputStream()))
                    .setFragmentDurationMs(500).setSampleCopyingEnabled(true).build()) {
                int outVideo = mux.addTrack(v);
                int outAudio = mux.addTrack(a);
                ByteBuffer buffer = ByteBuffer.allocateDirect(4*1024*1024);
                int frames = 0, packets = 0;
                long lastPts = Long.MIN_VALUE;
                int reordered = 0;
                while (extractor.getSampleTrackIndex() >= 0) {
                    if (socket != active) throw new IOException("Cancelled");
                    int flags = extractor.getSampleFlags();
                    if ((flags & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0)
                        throw new UnsupportedOperationException("Encrypted samples are unsupported.");
                    if (extractor.getSampleSize() > buffer.capacity() ||
                        (flags & MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0)
                        throw new UnsupportedOperationException("Unsupported sample size or incomplete frame.");
                    buffer.clear();
                    int size = extractor.readSampleData(buffer,0);
                    if (size < 0) throw new IOException("Truncated input");
                    buffer.position(0).limit(size);
                    boolean isVideo = extractor.getSampleTrackIndex() == video;
                    long pts = extractor.getSampleTime();
                    if (isVideo) {
                        if (pts < lastPts) reordered++;
                        lastPts = pts;
                        frames++;
                    } else packets++;
                    int key = (flags & MediaExtractor.SAMPLE_FLAG_SYNC) == 0 ? 0 : C.BUFFER_FLAG_KEY_FRAME;
                    mux.writeSampleData(isVideo ? outVideo : outAudio,buffer,new BufferInfo(pts,size,key));
                    extractor.advance();
                }
                Log.i(TAG,"frames=" + frames + " audioPackets=" + packets + " reordered=" + reordered);
            }
        } finally {
            extractor.release();
        }
    }

    private static int first(MediaExtractor extractor, String prefix) {
        for (int i=0; i<extractor.getTrackCount(); i++) {
            if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME,"").startsWith(prefix)) return i;
        }
        throw new UnsupportedOperationException("Both video and audio are required.");
    }

    private static Format format(MediaExtractor extractor, int index, String mime) {
        Format f = MediaFormatUtil.createFormatFromMediaFormat(extractor.getTrackFormat(index));
        if (!mime.equals(f.sampleMimeType) || f.drmInitData != null)
            throw new UnsupportedOperationException("Use an unprotected H.264 and AAC test clip.");
        return new Format.Builder().setSampleMimeType(mime).setInitializationData(f.initializationData)
            .setWidth(f.width).setHeight(f.height).setFrameRate(f.frameRate)
            .setSampleRate(f.sampleRate).setChannelCount(f.channelCount).build();
    }

    private void cancel() {
        Socket current = active;
        active = null;
        if (current != null) {
            new Thread(() -> { try { current.close(); } catch (IOException ignored) {} }).start();
            ready("Transfer cancelled. Buffered data may still play.");
        }
    }

    @Override protected void onDestroy() {
        cancel();
        super.onDestroy();
    }
}

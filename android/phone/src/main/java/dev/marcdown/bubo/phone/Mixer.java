package dev.marcdown.bubo.phone;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.exoplayer.audio.AudioOutput;
import androidx.media3.exoplayer.audio.AudioOutputProvider;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Stands in for the speaker: the player's sound is read at the pace of the clock, with silence where there is none. */
@UnstableApi
final class Mixer implements AudioOutputProvider {
    private static final int HELD = AudioEncoder.RATE / 5 * AudioEncoder.FRAME;

    private Track current;

    /** Fills the buffer with the sound due now. */
    synchronized int read(ByteBuffer into, int size) {
        for (int i = 0; i < size; i += AudioEncoder.FRAME) into.putInt(i, 0);
        if (current != null) current.pull(into, size);
        return size;
    }

    @Override public FormatSupport getFormatSupport(FormatConfig config) {
        return new FormatSupport.Builder().setFormatSupportLevel(
            config.format.pcmEncoding == C.ENCODING_PCM_16BIT ? FORMAT_SUPPORTED_DIRECTLY : FORMAT_UNSUPPORTED).build();
    }

    @Override public OutputConfig getOutputConfig(FormatConfig config) throws ConfigurationException {
        Format format = config.format;
        if (format.pcmEncoding != C.ENCODING_PCM_16BIT || format.sampleRate != AudioEncoder.RATE || format.channelCount != 2)
            throw new ConfigurationException("Not 48 kHz stereo");
        return new OutputConfig.Builder().setEncoding(format.pcmEncoding).setSampleRate(format.sampleRate)
            .setChannelMask(Util.getAudioTrackChannelConfig(format.channelCount)).setBufferSize(HELD)
            .setAudioAttributes(config.audioAttributes).build();
    }

    @Override public synchronized AudioOutput getAudioOutput(OutputConfig config) { return current = new Track(); }

    @Override public void addListener(Listener listener) {}
    @Override public void removeListener(Listener listener) {}
    @Override public void release() {}

    private synchronized void drop(Track track) { if (current == track) current = null; }

    private final class Track implements AudioOutput {
        private final ByteBuffer held = ByteBuffer.allocate(HELD).order(ByteOrder.nativeOrder());
        private boolean playing;
        private float volume = 1;
        private long frames, pulledAt;
        private int pulled;

        private void pull(ByteBuffer into, int size) {
            if (!playing) return;
            frames += pulled;
            pulledAt = System.nanoTime();
            held.flip();
            int most = Math.min(size, held.remaining());
            for (int i = 0; i < most; i++) into.put(i, held.get());
            held.compact();
            AudioEncoder.scale(into, most, volume);
            pulled = most / AudioEncoder.FRAME;
        }

        private long passed() {
            return playing ? Math.min(pulled, (System.nanoTime() - pulledAt) * AudioEncoder.RATE / 1_000_000_000) : 0;
        }

        @Override public void play() { synchronized (Mixer.this) { playing = true; } }

        @Override public void pause() {
            synchronized (Mixer.this) {
                frames += pulled;
                pulled = 0;
                playing = false;
            }
        }

        @Override public boolean write(ByteBuffer data, int count, long pts) {
            synchronized (Mixer.this) {
                int most = Math.min(data.remaining(), held.remaining());
                ByteBuffer part = data.duplicate();
                part.limit(part.position() + most);
                held.put(part);
                data.position(data.position() + most);
                return !data.hasRemaining();
            }
        }

        @Override public void flush() {
            synchronized (Mixer.this) {
                held.clear();
                frames = pulled = 0;
            }
        }

        @Override public long getPositionUs() {
            synchronized (Mixer.this) { return (frames + passed()) * 1_000_000 / AudioEncoder.RATE; }
        }

        @Override public void stop() {}
        @Override public void release() { drop(this); }
        @Override public void setVolume(float level) { volume = level; }
        @Override public boolean isOffloadedPlayback() { return false; }
        @Override public int getAudioSessionId() { return C.AUDIO_SESSION_ID_UNSET; }
        @Override public int getSampleRate() { return AudioEncoder.RATE; }
        @Override public long getBufferSizeInFrames() { return HELD / AudioEncoder.FRAME; }
        @Override public PlaybackParameters getPlaybackParameters() { return PlaybackParameters.DEFAULT; }
        @Override public boolean isStalled() { return false; }
        @Override public void addListener(Listener listener) {}
        @Override public void removeListener(Listener listener) {}
        @Override public void setPlaybackParameters(PlaybackParameters parameters) {}
        @Override public void setOffloadDelayPadding(int delay, int padding) {}
        @Override public void setOffloadEndOfStream() {}
        @Override public void attachAuxEffect(int effect) {}
        @Override public void setAuxEffectSendLevel(float level) {}
        @Override public void setPreferredDevice(android.media.AudioDeviceInfo device) {}
    }
}

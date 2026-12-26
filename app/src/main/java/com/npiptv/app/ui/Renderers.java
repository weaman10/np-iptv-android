package com.npiptv.app.ui;

import android.content.Context;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;

import com.npiptv.app.App;
import com.npiptv.app.data.Leveler;

import java.nio.ByteBuffer;

/** The decoders both players use: hardware first, the next one when it refuses; channels get an even volume. */
final class Renderers extends DefaultRenderersFactory {
    private final boolean level;

    Renderers(Context c, boolean live) {
        super(c);
        setEnableDecoderFallback(true);
        level = live && App.get().store.evenVolume();
    }

    @Override protected AudioSink buildAudioSink(Context c, boolean floatOutput, boolean playbackParams) {
        if (!level) return super.buildAudioSink(c, floatOutput, playbackParams);
        // Sound sent untouched to a receiver (Dolby, DTS) does not pass here.
        return new DefaultAudioSink.Builder(c)
                .setEnableAudioTrackPlaybackParams(playbackParams)
                .setAudioProcessors(new AudioProcessor[]{new Even()})
                .build();
    }

    private static final class Even extends BaseAudioProcessor {
        private Leveler leveler;

        @Override protected AudioFormat onConfigure(AudioFormat in) {
            return in.encoding == C.ENCODING_PCM_16BIT ? in : AudioFormat.NOT_SET;
        }

        @Override protected void onFlush() { leveler = new Leveler(inputAudioFormat.sampleRate, inputAudioFormat.channelCount); }

        @Override public void queueInput(ByteBuffer in) {
            ByteBuffer out = replaceOutputBuffer(in.remaining());
            while (in.remaining() >= 2) out.putShort(leveler.next(in.getShort()));
            out.flip();
        }
    }
}

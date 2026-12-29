package app.lecteurm3u;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;

import java.nio.ByteBuffer;

/** Branche l'amplificateur dans la chaîne audio du lecteur. */
final class BoostProcessor extends BaseAudioProcessor {
    private final Booster booster;

    BoostProcessor(Booster booster) { this.booster = booster; }

    @Override protected AudioFormat onConfigure(AudioFormat format) throws UnhandledAudioFormatException {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw new UnhandledAudioFormatException(format);
        return format;
    }

    @Override protected void onFlush() { booster.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount); }

    @Override public void queueInput(ByteBuffer input) {
        if (!input.hasRemaining()) return;
        ByteBuffer out = replaceOutputBuffer(input.remaining());
        booster.process(input, out);
        out.flip();
    }
}

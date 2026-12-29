package app.lecteurm3u;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;

import java.nio.ByteBuffer;

/** Branche l'amplificateur dans la chaîne audio du lecteur. */
final class BoostProcessor extends BaseAudioProcessor {
    private int n, max;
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
        int pk = 0;
        for (int i = out.position(); i + 1 < out.limit(); i += 2) pk = Math.max(pk, Math.abs((int) out.getShort(i)));
        max = Math.max(max, pk);
        if (++n % 40 == 0) { android.util.Log.i("BOOSTTEST", "gain=" + booster.gain + " crete=" + max); max = 0; }
    }
}

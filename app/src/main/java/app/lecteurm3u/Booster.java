package app.lecteurm3u;

import java.nio.ByteBuffer;

/**
 * Amplifie du son PCM 16 bits. Les passages faibles sont multipliés par le gain ; dès qu'un son
 * dépasserait le maximum, le limiteur réduit le gain aussitôt puis le relâche en douceur.
 */
final class Booster {
    private static final float LIMIT = 0.97f * 32767f;
    private static final float RELEASE_SECONDS = 0.25f;

    volatile float gain = 1f;
    private float reduction = 1f;
    private float release;
    private int channels = 2;
    private short[] samples = new short[0];

    void configure(int sampleRate, int channelCount) {
        channels = channelCount;
        release = 1f / (sampleRate * RELEASE_SECONDS);
        reduction = 1f;
    }

    void process(ByteBuffer in, ByteBuffer out) {
        float g = gain;
        if (g <= 1f) {
            reduction = 1f;
            out.put(in);
            return;
        }
        // Copie en bloc : bien plus léger que de lire les échantillons un par un dans le tampon.
        int count = in.remaining() / 2;
        if (samples.length < count) samples = new short[count];
        short[] s = samples;
        in.asShortBuffer().get(s, 0, count);
        in.position(in.position() + count * 2);
        for (int at = 0; at + channels <= count; at += channels) {
            int peak = 0;
            for (int c = 0; c < channels; c++) peak = Math.max(peak, Math.abs((int) s[at + c]));
            reduction += (1f - reduction) * release;
            if (peak * g * reduction > LIMIT) reduction = LIMIT / (peak * g);
            float factor = g * reduction;
            for (int c = 0; c < channels; c++) s[at + c] = (short) (s[at + c] * factor);
        }
        out.asShortBuffer().put(s, 0, count);
        out.position(out.position() + count * 2);
    }
}

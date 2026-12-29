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
        int frame = channels * 2;
        while (in.remaining() >= frame) {
            int at = in.position(), peak = 0;
            for (int c = 0; c < channels; c++) peak = Math.max(peak, Math.abs((int) in.getShort(at + c * 2)));
            reduction += (1f - reduction) * release;
            if (peak * g * reduction > LIMIT) reduction = LIMIT / (peak * g);
            float factor = g * reduction;
            for (int c = 0; c < channels; c++) out.putShort((short) Math.round(in.getShort() * factor));
        }
    }
}

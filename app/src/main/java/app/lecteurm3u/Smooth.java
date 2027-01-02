package app.lecteurm3u;

import java.util.Arrays;

/** Fluidité : cadence réelle de la vidéo, fréquence d'écran adaptée et explication des saccades. */
final class Smooth {
    private static final double[] STANDARD = {23.976, 24, 25, 29.97, 30, 50, 59.94, 60};

    private Smooth() {}

    /** Mesure la cadence à partir des horodatages, car les fichiers MKV l'indiquent rarement. */
    static final class Meter {
        private static final int FRAMES = 96;
        private final long[] times = new long[FRAMES];
        private int count;

        /** Renvoie la cadence une fois la mesure finie, 0 tant qu'elle ne l'est pas. */
        double add(long timeUs) {
            if (count > 0) {
                long gap = timeUs - times[count - 1];
                if (gap <= 0 || gap > 500000) count = 0;      // saut dans la vidéo : on recommence
            }
            times[count++] = timeUs;
            if (count < FRAMES) return 0;
            count = 0;
            long[] gaps = new long[FRAMES - 1];
            for (int i = 0; i < gaps.length; i++) gaps[i] = times[i + 1] - times[i];
            long[] sorted = gaps.clone();
            Arrays.sort(sorted);
            double median = sorted[sorted.length / 2];
            long frames = 0;                                  // une image sautée compte pour deux intervalles
            for (long g : gaps) frames += Math.max(1, Math.round(g / median));
            return standard(frames * 1e6 / (times[FRAMES - 1] - times[0]));
        }
    }

    static double standard(double fps) {
        double best = fps, gap = 0.004;
        for (double s : STANDARD) {
            double d = Math.abs(fps - s) / s;
            if (d < gap) {
                gap = d;
                best = s;
            }
        }
        return best;
    }

    /** Écart relatif entre l'écran et le multiple entier de la cadence le plus proche. */
    static double mismatch(double hz, double fps) {
        double k = Math.rint(hz / fps);
        return k < 1 ? 1 : Math.abs(hz / (k * fps) - 1);
    }

    static boolean matches(double hz, double fps) { return mismatch(hz, fps) < 0.002; }

    /** Indice de la fréquence à demander, ou -1 si l'actuelle convient ou si aucune n'est meilleure. */
    static int bestRate(double[] rates, double current, double fps) {
        if (fps <= 0 || mismatch(current, fps) < 0.0005) return -1;
        int best = -1;
        for (int i = 0; i < rates.length; i++) {
            if (!matches(rates[i], fps)) continue;
            if (best < 0 || mismatch(rates[i], fps) < mismatch(rates[best], fps) - 0.0003) best = i;
        }
        if (best < 0 || matches(current, fps) && mismatch(rates[best], fps) > mismatch(current, fps) - 0.0005) return -1;
        return best;
    }

    static String verdict(int stalls, double lostPerMinute, boolean tooHeavy, boolean software, double fps, double hz,
            double seconds) {
        if (stalls >= 2)
            return "RÉSEAU : la vidéo n'arrive pas assez vite (" + stalls + " coupures). Wi-Fi ou serveur du fournisseur.";
        if (lostPerMinute > 20)
            return tooHeavy || software ? "VIDÉO TROP LOURDE pour cette Fire TV : choisissez une version plus légère (HD plutôt que 4K)."
                    : "APPAREIL : trop d'images perdues. Redémarrez la Fire TV et fermez les autres apps.";
        if (stalls == 1) return "Une coupure réseau. À surveiller.";
        if (fps > 0 && !matches(hz, fps))
            return "ÉCRAN : vidéo à " + number(fps) + " images/s sur un écran à " + number(hz)
                    + " Hz. Activez la fréquence d'images d'origine dans les réglages d'affichage de la Fire TV.";
        if (fps <= 0 || seconds < 20) return "Mesure en cours, laissez la vidéo tourner...";
        return "Aucun problème mesuré.";
    }

    static String number(double d) {
        double r = Math.round(d * 100) / 100.0;
        return (r == Math.rint(r) ? String.valueOf((long) r) : String.valueOf(r)).replace('.', ',');
    }
}

package com.npiptv.app.data;

/**
 * Evens out the volume between channels and between programmes and adverts: follows how loud the
 * sound is over the last seconds and turns it slowly towards one level. 16-bit samples, any channel count.
 */
public final class Leveler {
    private static final double TARGET = -20, MAX_UP = 12, MAX_DOWN = -15;   // dB
    /** Quieter than this is silence or a pause: keep the volume as it is. */
    private static final double GATE = -50;
    private static final double CEILING = 0.95;

    private final int block;
    private final double blockSec;
    private double energy;         // of the current block
    private int count;
    private double level = Double.NaN;   // smoothed, dB
    private double gainDb;
    private double gain = 1, wanted = 1, limit = 1;

    public Leveler(int sampleRate, int channels) {
        block = Math.max(1, sampleRate / 10) * channels;
        blockSec = 0.1;
    }

    public short next(short in) {
        double x = in / 32768.0;
        energy += x * x;
        if (++count >= block) {
            step();
            count = 0;
            energy = 0;
        }
        gain += (wanted - gain) * 0.0005;   // no clicks between blocks
        double y = x * gain;
        double peak = Math.abs(y) * limit;
        if (peak > CEILING) limit = CEILING / Math.abs(y);
        else limit = Math.min(1, limit + 0.00001);
        return (short) Math.round(y * limit * 32767);
    }

    private void step() {
        double db = 10 * Math.log10(energy / count + 1e-12);
        if (db < GATE) return;
        if (Double.isNaN(level)) level = db;
        // Louder is noticed at once (an advert), quieter only when it lasts (a pause in the dialogue).
        else level += (db - level) * (db > level ? 0.12 : 0.03);
        double to = Math.max(MAX_DOWN, Math.min(MAX_UP, TARGET - level));
        double up = 3 * blockSec, down = 12 * blockSec;
        gainDb += Math.max(-down, Math.min(up, to - gainDb));
        wanted = Math.pow(10, gainDb / 20);
    }
}

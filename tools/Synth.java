import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Writes the menu music and interface sounds as WAV files: java tools/Synth.java outDir. Every loop wraps round without a seam. */
public class Synth {
    static final int SR = 44100;
    static float[] L, R, SL, SR_;      // dry and "send" (goes into the reverb) buffers
    static int len;
    static final Random rnd = new Random(7);

    static void begin(double seconds) {
        len = (int) (seconds * SR);
        L = new float[len]; R = new float[len]; SL = new float[len]; SR_ = new float[len];
    }

    static double hz(double midi) { return 440 * Math.pow(2, (midi - 69) / 12); }

    interface Osc { double at(double phase, double t); }

    /** Band-limited saw. */
    static double saw(double p, double dt) {
        double v = 2 * p - 1;
        if (p < dt) { double x = p / dt; v -= x + x - x * x - 1; }
        else if (p > 1 - dt) { double x = (p - 1) / dt; v -= x * x + x + x + 1; }
        return v;
    }

    static void put(int i, double v, double pan, double send) {
        int k = Math.floorMod(i, len);
        double l = v * Math.sqrt(0.5 - pan / 2) * 1.2, r = v * Math.sqrt(0.5 + pan / 2) * 1.2;
        L[k] += l; R[k] += r; SL[k] += l * send; SR_[k] += r * send;
    }

    /** kind 0 = electric piano, 1 = pad (3 detuned saws, soft), 2 = bass, 3 = pluck saw, 4 = bell, 5 = strings short, 6 = lead, 7 = sub sine */
    static void note(int kind, double at, double dur, double midi, double amp, double pan, double send) {
        double f = hz(midi), a, d, s, r, cut0, cut1, cutT;
        switch (kind) {
            case 0 -> { a = .004; d = 1.6; s = .0; r = .35; cut0 = 2600; cut1 = 900; cutT = .5; }
            case 1 -> { a = dur * .35; d = 1; s = 1; r = 1.4; cut0 = 700; cut1 = 1500; cutT = dur; }
            case 2 -> { a = .004; d = .25; s = .55; r = .06; cut0 = 1100; cut1 = 260; cutT = .14; }
            case 3 -> { a = .002; d = .22; s = .0; r = .12; cut0 = 4200; cut1 = 700; cutT = .12; }
            case 4 -> { a = .002; d = 2.6; s = 0; r = .8; cut0 = 9000; cut1 = 5000; cutT = 1; }
            case 5 -> { a = .012; d = .3; s = .25; r = .1; cut0 = 2600; cut1 = 1200; cutT = .2; }
            case 6 -> { a = .03; d = .4; s = .7; r = .25; cut0 = 3000; cut1 = 2100; cutT = .5; }
            default -> { a = .01; d = .5; s = .8; r = .08; cut0 = 9000; cut1 = 9000; cutT = 1; }
        }
        int start = (int) (at * SR), n = (int) ((dur + r) * SR);
        double[] ph = {rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble()};
        double[] det = {1, 1.0045, 0.9957};
        double lp = 0, bp = 0, rel = 0;
        for (int i = 0; i < n; i++) {
            double t = i / (double) SR, env;
            if (t < a) env = t / a;
            else env = s + (1 - s) * Math.exp(-(t - a) / (d * .45));
            if (t > dur) { if (rel == 0) rel = 1; env *= Math.max(0, 1 - (t - dur) / r); }
            double v;
            double w = 2 * Math.PI * f * t;
            switch (kind) {
                case 0 -> v = Math.sin(w + 1.1 * Math.exp(-t * 3) * Math.sin(w) + .25 * Math.exp(-t * 14) * Math.sin(w * 14)) * (1 + .12 * Math.sin(2 * Math.PI * 4.6 * t));
                case 4 -> v = Math.sin(w + 1.4 * Math.exp(-t * 2.2) * Math.sin(w * 3.5)) * .8 + .2 * Math.sin(w * 2) * Math.exp(-t * 3);
                case 7 -> v = Math.sin(w) + .15 * Math.sin(2 * w);
                default -> {
                    v = 0;
                    int voices = kind == 2 ? 1 : 3;
                    double vib = kind == 6 ? 1 + .004 * Math.sin(2 * Math.PI * 5.2 * t) * Math.min(1, t * 2) : 1;
                    for (int k = 0; k < voices; k++) {
                        double dt = f * det[k] * vib / SR;
                        ph[k] += dt;
                        if (ph[k] >= 1) ph[k] -= 1;
                        v += saw(ph[k], dt);
                    }
                    v /= voices == 1 ? 1.4 : 2.2;
                }
            }
            if (kind != 7 && kind != 4) {
                double cut = cut1 + (cut0 - cut1) * Math.exp(-t / cutT);
                if (kind == 1) cut = cut0 + (cut1 - cut0) * Math.sin(Math.PI * Math.min(1, t / (dur + r)));
                double g = 2 * Math.sin(Math.PI * Math.min(cut, 9000) / SR), q = kind == 3 || kind == 2 ? .75 : 1.3;
                lp += g * bp;
                double hp = v - lp - q * bp;
                bp += g * hp;
                v = lp;
            }
            put(start + i, v * env * amp, pan, send);
        }
    }

    static void kick(double at, double amp, double deep) {
        int s = (int) (at * SR);
        double p = 0;
        for (int i = 0; i < SR * .42; i++) {
            double t = i / (double) SR, f = deep + 130 * Math.exp(-t * 38);
            p += f / SR;
            put(s + i, amp * (Math.sin(2 * Math.PI * p) * Math.exp(-t * 9) + .25 * (rnd.nextDouble() - .5) * Math.exp(-t * 300)), 0, .02);
        }
    }

    static void snare(double at, double amp, double tone, double decay, double send) {
        int s = (int) (at * SR);
        double hp = 0, last = 0;
        for (int i = 0; i < SR * .5; i++) {
            double t = i / (double) SR, n = rnd.nextDouble() * 2 - 1;
            hp = .82 * (hp + n - last); last = n;
            put(s + i, amp * (hp * .6 * Math.exp(-t * decay) + .5 * Math.sin(2 * Math.PI * tone * t) * Math.exp(-t * 28)), 0, send);
        }
    }

    static void hat(double at, double amp, double decay, double pan) {
        int s = (int) (at * SR);
        double hp = 0, last = 0, h2 = 0, l2 = 0;
        for (int i = 0; i < SR * Math.min(.4, 7 / decay); i++) {
            double t = i / (double) SR, n = rnd.nextDouble() * 2 - 1;
            hp = .45 * (hp + n - last); last = n;
            h2 = .5 * (h2 + hp - l2); l2 = hp;
            put(s + i, amp * h2 * 1.8 * Math.exp(-t * decay), pan, .04);
        }
    }

    static void tom(double at, double amp, double f0, double pan) {
        int s = (int) (at * SR);
        double p = 0, lp = 0;
        for (int i = 0; i < SR * .7; i++) {
            double t = i / (double) SR;
            p += (f0 + f0 * .7 * Math.exp(-t * 22)) / SR;
            lp += .12 * (rnd.nextDouble() * 2 - 1 - lp);
            put(s + i, amp * (Math.sin(2 * Math.PI * p) * Math.exp(-t * 7) + lp * .5 * Math.exp(-t * 26)), pan, .28);
        }
    }

    /** Eight-comb stereo reverb and an echo, run twice over the loop so the end rings into the start. */
    static void space(double size, double wet, double echo, double feedback, double echoWet) {
        int[] c = {1557, 1617, 1491, 1422, 1277, 1356, 1188, 1116};
        for (int ch = 0; ch < 2; ch++) {
            float[] in = ch == 0 ? SL : SR_, out = ch == 0 ? L : R, other = ch == 0 ? SR_ : SL;
            double[][] comb = new double[8][];
            double[] damp = new double[8];
            for (int k = 0; k < 8; k++) comb[k] = new double[c[k] + ch * 23];
            double[] a1 = new double[556 + ch * 23], a2 = new double[441 + ch * 23];
            double[] dl = new double[Math.max(1, (int) (echo * SR))];
            for (int pass = 0; pass < 2; pass++) for (int i = 0; i < len; i++) {
                int n = pass * len + i;
                double e = dl[n % dl.length];
                dl[n % dl.length] = other[i] + e * feedback;     // the echo hops from side to side
                double x = in[i] + e * .4, sum = 0;
                for (int k = 0; k < 8; k++) {
                    double[] b = comb[k];
                    int p = n % b.length;
                    double y = b[p];
                    sum += y;
                    damp[k] = y * .7 + damp[k] * .3;
                    b[p] = x * .05 + damp[k] * size;
                }
                int p = n % a1.length;
                double y = a1[p] - .5 * sum;
                a1[p] = sum + .5 * a1[p];
                p = n % a2.length;
                double z = a2[p] - .5 * y;
                a2[p] = y + .5 * a2[p];
                if (pass == 1) out[i] += z * wet + e * echoWet;
            }
        }
    }

    static void write(File f, double peak) throws IOException {
        double max = 1e-6, dcL = 0, dcR = 0;
        for (int i = 0; i < len; i++) {
            // gentle glue
            L[i] = (float) Math.tanh(L[i] * 1.1); R[i] = (float) Math.tanh(R[i] * 1.1);
            max = Math.max(max, Math.max(Math.abs(L[i]), Math.abs(R[i])));
        }
        ByteBuffer b = ByteBuffer.allocate(44 + len * 4).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + len * 4).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 2)
                .putInt(SR).putInt(SR * 4).putShort((short) 4).putShort((short) 16).put("data".getBytes()).putInt(len * 4);
        for (int i = 0; i < len; i++) {
            b.putShort((short) Math.round(L[i] / max * peak * 32767));
            b.putShort((short) Math.round(R[i] / max * peak * 32767));
        }
        Files.write(f.toPath(), b.array());
        double sq = 0;
        for (int i = 0; i < len; i++) sq += Math.pow(L[i] / max * peak, 2);
        System.out.printf("%s %.1f s, rms %.1f dB%n", f.getName(), len / (double) SR, 10 * Math.log10(sq / len));
    }

    // --- pieces ---------------------------------------------------------------------------------

    static void night(File out) throws IOException {
        double beat = 60 / 74.0, bar = beat * 4;
        int bars = 16;
        begin(bars * bar);
        int[][] ch = {{53, 60, 63, 68, 67}, {55, 58, 62, 65, 70}, {51, 58, 62, 67, 65}, {48, 58, 63, 67, 62}};      // Fm9 Gm7 Ebmaj7 Cm9
        int[] scale = {72, 75, 77, 79, 82, 84, 87};
        int walk = 3;
        for (int b = 0; b < bars; b++) {
            double t = b * bar;
            int[] c = ch[b % 4];
            for (int k = 1; k < c.length; k++) {
                note(0, t + k * .012, beat * 1.6, c[k], .16, (k - 3) * .22, .35);
                note(0, t + beat * 2.5 + k * .01, beat * 1.1, c[k], .10, (3 - k) * .22, .35);
            }
            note(1, t, bar * .95, c[2], .07, -.3, .6);
            note(1, t, bar * .95, c[3], .07, .3, .6);
            note(7, t, beat * 1.4, c[0] - 12, .15, 0, 0);
            note(7, t + beat * 2.5, beat * 1.2, c[0] - 12 + (b % 2 == 0 ? 0 : 7), .12, 0, 0);
            boolean full = b >= 2;
            kick(t, .55, 46);
            kick(t + beat * 2.5, .42, 46);
            if (full) {
                snare(t + beat, .24, 190, 17, .25);
                snare(t + beat * 3, .26, 190, 17, .25);
                for (int e = 0; e < 8; e++) hat(t + e * beat / 2 + (e % 2 == 1 ? beat * .09 : 0), e % 2 == 0 ? .10 : .06, e == 7 ? 22 : 60, .25);
            }
            if (b % 4 != 3 || b >= 8) for (int e = 0; e < 4; e++) {
                if (rnd.nextDouble() < (b < 4 ? .3 : .55)) {
                    walk = Math.max(0, Math.min(scale.length - 1, walk + rnd.nextInt(3) - 1));
                    double off = rnd.nextBoolean() ? 0 : beat / 2 + beat * .08;
                    note(b >= 8 && b < 12 ? 4 : 0, t + e * beat + off, beat * .9, scale[walk], b >= 8 && b < 12 ? .07 : .12, .15, .7);
                }
            }
        }
        double lp = 0;
        for (int i = 0; i < len; i++) {        // a little tape hiss and the odd crackle
            lp += .3 * (rnd.nextDouble() - .5 - lp);
            double v = lp * .010 + (rnd.nextInt(9000) == 0 ? (rnd.nextDouble() - .5) * .12 : 0);
            L[i] += v; R[i] += v * .8;
        }
        space(.80, .9, beat * .75, .35, .22);
        write(out, .80);
    }

    static void neon(File out) throws IOException {
        double beat = 60 / 102.0, bar = beat * 4;
        int bars = 24;
        begin(bars * bar);
        int[][] ch = {{45, 57, 60, 64}, {41, 57, 60, 65}, {48, 55, 60, 64}, {43, 55, 59, 62}};
        int[] lead = {76, -1, 74, 72, 71, -1, 72, 74, 76, -1, 79, -1, 76, 74, 72, -1, 72, -1, 71, 72, 74, -1, 76, -1, 74, -1, -1, 71, 67, -1, -1, -1};
        for (int b = 0; b < bars; b++) {
            double t = b * bar;
            int[] c = ch[b % 4];
            for (int k = 1; k < 4; k++) note(1, t, bar * .96, c[k], .11, (k - 2) * .55, .6);
            for (int e = 0; e < 8; e++) note(2, t + e * beat / 2, beat * .42, c[0] - (e % 4 == 3 ? 0 : 12), .30, 0, 0);
            if (b >= 4) for (int e = 0; e < 16; e++) {
                int n = c[1 + (e % 3)] + 12 + (e % 8 >= 4 ? 12 : 0);
                note(3, t + e * beat / 4, beat * .2, n, .105, Math.sin(e * .8) * .6, .45);
            }
            if (b >= 4 || b >= 2) for (int e = 0; e < 4; e++) kick(t + e * beat, .62, 48);
            if (b >= 4) {
                snare(t + beat, .34, 175, 11, .55);
                snare(t + beat * 3, .34, 175, 11, .55);
                for (int e = 0; e < 8; e++) hat(t + e * beat / 2 + beat / 4, .07, 45, -.2);
            }
            if (b >= 12 && b < 20) for (int e = 0; e < 8; e++) {
                int n = lead[(b % 4) * 8 + e];
                if (n > 0) note(6, t + e * beat / 2, beat * .45, n, .13, .1, .7);
            }
        }
        // the whole mix breathes with the kick
        for (int i = 0; i < len; i++) {
            double t = i / (double) SR;
            if (t < 2 * bar) continue;
            double ph = t % beat, g = 1 - .16 * Math.exp(-ph * 9);
            L[i] *= g; R[i] *= g;
        }
        space(.82, .8, beat * .75, .4, .25);
        write(out, .80);
    }

    static void daybreak(File out) throws IOException {
        double beat = 60 / 66.0, bar = beat * 4;
        int bars = 16;
        begin(bars * bar);
        int[][] ch = {{38, 57, 61, 64, 66}, {35, 57, 62, 66, 69}, {43, 57, 59, 62, 66}, {45, 55, 59, 62, 64}};
        int[][] bells = {{78, 81, 85, 88}, {78, 81, 83, 86}, {79, 83, 86, 90}, {76, 79, 83, 86}};
        for (int b = 0; b < bars; b += 2) {
            double t = b * bar;
            int[] c = ch[b / 2 % 4];
            for (int k = 1; k < 5; k++) {
                note(1, t - beat * .5, bar * 2, c[k], .12, (k - 2.5) * .5, .8);
                note(1, t - beat * .5, bar * 2, c[k] + 12, .035, (2.5 - k) * .5, .9);
            }
            note(7, t, bar * 1.9, c[0], .085, 0, .1);
        }
        for (int b = 0; b < bars; b++) {
            double t = b * bar;
            int[] c = bells[b / 2 % 4];
            int count = b < 4 ? 2 : 3;
            for (int k = 0; k < count; k++) {
                double at = t + (k * 1.5 + (b % 2) * .5) * beat;
                note(4, at, beat, c[(k * 3 + b) % 4], .10 - k * .02, (k - 1) * .5, .9);
            }
            if (b >= 8) for (int e = 0; e < 4; e++) note(0, t + e * beat + beat / 2, beat, ch[b / 2 % 4][1 + e] + 12, .07, (e - 1.5) * .3, .7);
        }
        space(.88, 1.25, beat * 1.5, .5, .3);
        write(out, .74);
    }

    static void arena(File out) throws IOException {
        double beat = 60 / 124.0, bar = beat * 4;
        int bars = 24;
        begin(bars * bar);
        int[] root = {38, 38, 34, 36};
        int[][] ch = {{62, 65, 69}, {62, 65, 69}, {58, 62, 65}, {60, 64, 67}};
        double[] hits = {0, .75, 1.5, 2, 2.75, 3.25};
        for (int b = 0; b < bars; b++) {
            double t = b * bar;
            int c = b % 4;
            for (int e = 0; e < 8; e++) note(2, t + e * beat / 2, beat * .3, root[c] + (e == 3 || e == 6 ? 12 : 0), e % 2 == 0 ? .32 : .22, 0, .02);
            for (double h : hits) tom(t + h * beat, h == 0 || h == 2 ? .5 : .32, h % 1 == 0 ? 62 : 88, Math.sin(h * 2) * .5);
            kick(t, .7, 44);
            kick(t + beat * 2, .6, 44);
            if (b >= 4) {
                snare(t + beat, .30, 165, 14, .4);
                snare(t + beat * 3, .32, 165, 14, .4);
                for (int e = 0; e < 16; e++) hat(t + e * beat / 4, e % 4 == 2 ? .08 : .04, 70, e % 2 == 0 ? .3 : -.3);
            }
            if (b >= 8) for (int e = 0; e < 8; e++) {
                if (e == 2 || e == 5) continue;
                note(5, t + e * beat / 2, beat * .28, ch[c][e % 3], .15, -.35, .4);
                note(5, t + e * beat / 2, beat * .28, ch[c][(e + 1) % 3] + (b >= 16 ? 12 : 0), .11, .35, .4);
            }
            if (b >= 4) for (int k = 0; k < 3; k++) note(1, t, bar * .95, ch[c][k] - 12, .07, (k - 1) * .6, .6);
            if (b >= 16 && c % 2 == 0) note(6, t, bar * 1.6, ch[c][2] + 12, .10, 0, .7);
            if (c == 3) for (int e = 0; e < 4; e++) tom(t + beat * (3 + e / 4.0), .3 + e * .06, 120 - e * 14, e * .25 - .4);
        }
        space(.78, .7, beat * .75, .3, .14);
        write(out, .82);
    }

    static void ui(File dir) throws IOException {
        begin(.06); note(4, 0, .01, 96, .3, 0, 0); fade(.03); write(new File(dir, "hover.wav"), .10);
        begin(.12); note(7, 0, .03, 74, .5, 0, 0); hat(0, .3, 160, 0); fade(.09); write(new File(dir, "click.wav"), .42);
        begin(.2); note(4, 0, .04, 76, .3, 0, 0); note(4, .045, .05, 83, .25, 0, 0); fade(.16); write(new File(dir, "tab.wav"), .30);
        begin(.22); note(4, 0, .04, 79, .3, 0, 0); note(4, .06, .06, 86, .3, 0, 0); fade(.18); write(new File(dir, "on.wav"), .34);
        begin(.22); note(4, 0, .04, 81, .3, 0, 0); note(4, .06, .06, 74, .3, 0, 0); fade(.18); write(new File(dir, "off.wav"), .30);
        begin(.5); note(0, 0, .2, 67, .3, 0, 0); note(0, .04, .2, 74, .3, 0, 0); note(4, .08, .2, 79, .2, 0, 0); fade(.42); write(new File(dir, "open.wav"), .34);
        begin(.35); note(0, 0, .1, 74, .3, 0, 0); note(0, .05, .12, 67, .3, 0, 0); fade(.3); write(new File(dir, "close.wav"), .28);
    }

    /** Interface sounds don't loop: silence the tail that wrapped round and fade out. */
    static void fade(double from) {
        int s = (int) (from * SR);
        for (int i = s; i < len; i++) {
            float k = Math.max(0, 1 - (i - s) / (float) (len - s));
            L[i] *= k * k; R[i] *= k * k;
        }
        for (int i = 0; i < 40; i++) { L[i] *= i / 40f; R[i] *= i / 40f; }
    }

    public static void main(String[] a) throws Exception {
        File d = new File(a[0]);
        d.mkdirs();
        night(new File(d, "night.wav"));
        neon(new File(d, "neon.wav"));
        daybreak(new File(d, "daybreak.wav"));
        arena(new File(d, "arena.wav"));
        ui(d);
    }
}

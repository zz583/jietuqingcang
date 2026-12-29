package cn.jietuqingcang.app;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** 在手机上认图片里的字（PP-OCRv4 模型，不联网）。只按横排文字处理，够看截图用。 */
final class Reader {
    private static final int H = 48, MAX_W = 640, MAX_LINES = 48, BATCH = 6;
    /** 找字的位置用小一点的图就够，认字仍用原来的大小 */
    private static final float FIND = .6f;
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession det, rec;
    private final String[] chars;

    Reader(byte[] detModel, byte[] recModel, int threads) throws OrtException {
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(threads);
        det = env.createSession(detModel, o);
        rec = env.createSession(recModel, o);
        chars = rec.getMetadata().getCustomMetadata().get("character").split("\n", -1);
    }

    /** px 是 ARGB 像素 */
    String read(int[] px, int w, int h) throws OrtException {
        List<int[]> boxes = find(px, w, h);
        // 从上到下、从左到右拼起来
        Collections.sort(boxes, new Comparator<int[]>() {
            @Override
            public int compare(int[] a, int[] b) {
                return a[1] != b[1] ? Integer.compare(a[1], b[1]) : Integer.compare(a[0], b[0]);
            }
        });
        final int n = Math.min(boxes.size(), MAX_LINES);
        final int[] width = new int[n];
        List<Integer> order = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            int[] b = boxes.get(i);
            width[i] = Math.max(16, Math.min(MAX_W, Math.round((b[2] - b[0]) * (float) H / (b[3] - b[1]))));
            order.add(i);
        }
        // 长短相近的放一批，少算空白
        Collections.sort(order, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Integer.compare(width[a], width[b]);
            }
        });
        String[] text = new String[n];
        for (int s = 0; s < n; s += BATCH) {
            List<Integer> part = order.subList(s, Math.min(n, s + BATCH));
            recognize(px, w, h, boxes, part, width, text);
        }
        StringBuilder out = new StringBuilder();
        for (String t : text) if (t.length() > 0) out.append(t).append('\n');
        return out.toString();
    }

    private List<int[]> find(int[] px, int w, int h) throws OrtException {
        int dw = Math.max(32, Math.round(w * FIND / 32) * 32), dh = Math.max(32, Math.round(h * FIND / 32) * 32);
        float[] in = new float[3 * dw * dh];
        sample(px, w, h, 0, 0, w, h, dw, dh, in, 0, dw, dh);
        float[] p = new float[dw * dh];
        run(det, in, new long[]{1, 3, dh, dw}, p);
        List<int[]> boxes = new ArrayList<int[]>();
        boolean[] seen = new boolean[p.length];
        int[] stack = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            if (seen[i] || p[i] <= .3f) continue;
            int top = 0, x0 = dw, y0 = dh, x1 = 0, y1 = 0, area = 0;
            float score = 0;
            stack[top++] = i;
            seen[i] = true;
            while (top > 0) {
                int k = stack[--top], x = k % dw, y = k / dw;
                area++;
                score += p[k];
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
                if (x > 0 && !seen[k - 1] && p[k - 1] > .3f) { seen[k - 1] = true; stack[top++] = k - 1; }
                if (x < dw - 1 && !seen[k + 1] && p[k + 1] > .3f) { seen[k + 1] = true; stack[top++] = k + 1; }
                if (y > 0 && !seen[k - dw] && p[k - dw] > .3f) { seen[k - dw] = true; stack[top++] = k - dw; }
                if (y < dh - 1 && !seen[k + dw] && p[k + dw] > .3f) { seen[k + dw] = true; stack[top++] = k + dw; }
            }
            int bw = x1 - x0 + 1, bh = y1 - y0 + 1;
            if (area < 12 || bh < 3 || score / area < .5f || bh > bw * 3) continue;
            float d = bw * bh * 1.6f / (2f * (bw + bh)), sx = (float) w / dw, sy = (float) h / dh;
            int[] b = {(int) Math.max(0, (x0 - d) * sx), (int) Math.max(0, (y0 - d) * sy),
                    (int) Math.min(w, (x1 + 1 + d) * sx), (int) Math.min(h, (y1 + 1 + d) * sy)};
            if (b[2] - b[0] > 3 && b[3] - b[1] > 3) boxes.add(b);
        }
        return boxes;
    }

    private void recognize(int[] px, int w, int h, List<int[]> boxes, List<Integer> part, int[] width, String[] text) throws OrtException {
        int n = part.size(), tw = 0;
        for (int i : part) tw = Math.max(tw, width[i]);
        tw = (tw + 7) / 8 * 8;
        float[] in = new float[n * 3 * H * tw];
        for (int k = 0; k < n; k++) {
            int[] b = boxes.get(part.get(k));
            sample(px, w, h, b[0], b[1], b[2], b[3], width[part.get(k)], H, in, k * 3 * H * tw, tw, H);
        }
        OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(in), new long[]{n, 3, H, tw});
        OrtSession.Result r = null;
        try {
            r = rec.run(Collections.singletonMap(rec.getInputNames().iterator().next(), t));
            OnnxTensor o = (OnnxTensor) r.get(0);
            long[] s = o.getInfo().getShape();
            int steps = (int) s[1], c = (int) s[2];
            FloatBuffer f = o.getFloatBuffer();
            float[] row = new float[c];
            for (int k = 0; k < n; k++) {
                StringBuilder out = new StringBuilder();
                int last = 0;
                for (int j = 0; j < steps; j++) {
                    f.get(row);
                    int best = 0;
                    for (int q = 1; q < c; q++) if (row[q] > row[best]) best = q;
                    if (best != 0 && best != last && row[best] > .4f) out.append(best <= chars.length ? chars[best - 1] : " ");
                    last = best;
                }
                text[part.get(k)] = out.toString().trim();
            }
        } finally {
            if (r != null) r.close();
            t.close();
        }
    }

    private void run(OrtSession s, float[] in, long[] shape, float[] out) throws OrtException {
        OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(in), shape);
        OrtSession.Result r = null;
        try {
            r = s.run(Collections.singletonMap(s.getInputNames().iterator().next(), t));
            ((OnnxTensor) r.get(0)).getFloatBuffer().get(out);
        } finally {
            if (r != null) r.close();
            t.close();
        }
    }

    /** 把一块区域缩放到 tw×th，按蓝绿红三层写进 out，数值范围 -1 到 1 */
    private static void sample(int[] px, int w, int h, int x0, int y0, int x1, int y1, int tw, int th, float[] out, int off, int stride, int rows) {
        float fx = (float) (x1 - x0) / tw, fy = (float) (y1 - y0) / th;
        int plane = stride * rows;
        for (int y = 0; y < th; y++) {
            float v = Math.max(0, Math.min(h - 1, y0 + (y + .5f) * fy - .5f));
            int ya = (int) v, yb = Math.min(h - 1, ya + 1);
            v -= ya;
            for (int x = 0; x < tw; x++) {
                float u = Math.max(0, Math.min(w - 1, x0 + (x + .5f) * fx - .5f));
                int xa = (int) u, xb = Math.min(w - 1, xa + 1);
                u -= xa;
                int a = px[ya * w + xa], b = px[ya * w + xb], c = px[yb * w + xa], d = px[yb * w + xb];
                float ka = (1 - u) * (1 - v), kb = u * (1 - v), kc = (1 - u) * v, kd = u * v;
                int o = off + y * stride + x;
                for (int k = 0; k < 3; k++) {
                    int sh = 8 * k;
                    out[o + k * plane] = ((a >> sh & 255) * ka + (b >> sh & 255) * kb + (c >> sh & 255) * kc + (d >> sh & 255) * kd) / 127.5f - 1;
                }
            }
        }
    }
}

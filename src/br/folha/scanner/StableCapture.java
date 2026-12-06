package br.folha.scanner;

final class StableCapture {
    private float[] anchor;
    private long since, absentSince = -1;
    private boolean captured;

    void clear() { anchor = null; captured = false; absentSince = -1; }

    void photographed(float[] corners) {
        captured = true;
        anchor = corners == null ? null : corners.clone();
        absentSince = -1;
    }

    /**
     * Leitura sem efeito: a folha está parada sobre a âncora há pelo menos 600 ms
     * (o disparo pede 1000 ms), então o contorno já pode mostrar o estado estável.
     * Não muda anchor/captured/since: a única trava de disparo continua sendo ready().
     */
    boolean isSettled(float[] corners, long now, boolean phoneSteady) {
        if (!phoneSteady || captured || anchor == null || corners == null) return false;
        if (distance(anchor, corners) > .025f) return false;
        return now - since >= 600;
    }

    /**
     * Leitura sem efeito: fração 0..1 do tempo de estabilidade (1000 ms) sobre
     * a mesma âncora e o mesmo limiar 0,025 de ready()/isSettled(). Zero sem
     * âncora, sem cantos, com o telefone mexendo ou depois de fotografar
     * (captured): quando ready() dispara, photographed() zera a leitura
     * seguinte. Alimenta o anel de progresso do disparador.
     */
    float progress(float[] corners, long now, boolean phoneSteady) {
        if (!phoneSteady || captured || anchor == null || corners == null) return 0;
        if (distance(anchor, corners) > .025f) return 0;
        return Math.min(1, (now - since) / 1000f);
    }

    boolean ready(float[] corners, long now, boolean phoneSteady) {
        if (!phoneSteady) {
            // Preserve the last shot's lock so shaking the phone cannot duplicate a page.
            if (!captured) anchor = null;
            absentSince = -1;
            return false;
        }
        if (corners == null) {
            if (absentSince < 0) absentSince = now;
            // Carência de 550 ms antes de apagar a âncora (1.55, D5): ela já
            // valia depois da captura e agora vale também antes — um único
            // quadro sem detecção não zera mais a estabilidade de 1 s. Só
            // uma ausência contínua de 550 ms apaga a âncora.
            if (now - absentSince >= 550) clearAfterAbsence();
            return false;
        }
        absentSince = -1;
        if (captured && (anchor == null || distance(anchor, corners) < .10f)) return false;
        if (captured || anchor == null || distance(anchor, corners) > .025f) {
            anchor = corners.clone();
            captured = false;
            since = now;
            return false;
        }
        if (now - since < 1000) return false;
        photographed(corners);
        return true;
    }

    private void clearAfterAbsence() { anchor = null; captured = false; }
    private static float distance(float[] a, float[] b) {
        float maximum = 0;
        for (int i = 0; i < 8; i++) maximum = Math.max(maximum, Math.abs(a[i] - b[i]));
        return maximum;
    }
}

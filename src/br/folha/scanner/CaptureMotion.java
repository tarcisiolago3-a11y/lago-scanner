package br.folha.scanner;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;

/** Supplies a recent-motion check while the automatic camera is active. */
final class CaptureMotion implements SensorEventListener {
    private static final long SETTLE_MS = 350;
    private static final float LINEAR_LIMIT = .65f;
    private static final float ACCELEROMETER_LIMIT = .9f;
    private static final float GYROSCOPE_LIMIT = .13f;
    private final SensorManager manager;
    private boolean listening, hasGravity;
    private long quietAfter;
    private float gravityX, gravityY, gravityZ;

    CaptureMotion(Context context) {
        manager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
    }

    void setEnabled(boolean enabled) {
        if (manager == null || enabled == listening) return;
        if (!enabled) {
            manager.unregisterListener(this);
            listening = false;
            return;
        }

        hasGravity = false;
        boolean acceleration = register(Sensor.TYPE_LINEAR_ACCELERATION) || register(Sensor.TYPE_ACCELEROMETER);
        boolean rotation = register(Sensor.TYPE_GYROSCOPE);
        listening = acceleration || rotation;
        if (!listening) {
            // 1.55 (C6): nenhum sensor de movimento — antes, o isSteady
            // devolvia true e a auto-captura disparava sem o portão de
            // estabilidade, silenciosamente. Agora fica registrado e o
            // portão não libera (ver isSteady).
            android.util.Log.w("Folha", "Sem sensor de movimento: a captura automática fica sem o portão de estabilidade");
        }
        quietAfter = SystemClock.elapsedRealtime() + SETTLE_MS;
    }

    private boolean register(int type) {
        Sensor sensor = manager.getDefaultSensor(type);
        return sensor != null && manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
    }

    /**
     * O telefone está parado há pelo menos {@link #SETTLE_MS} ms. Sem sensor
     * de movimento ({@code listening == false}), NÃO está parado (1.55, C6):
     * antes, devolvia true e a captura automática disparava sem o portão de
     * estabilidade — o "não sei" virava "parado". Sem sensor, o automático
     * nunca dispara sozinho; o obturador manual continua funcionando.
     */
    boolean isSteady(long now) {
        return listening && now >= quietAfter;
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!listening || event.values.length < 3) return;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        float limit;
        switch (event.sensor.getType()) {
            case Sensor.TYPE_LINEAR_ACCELERATION:
                limit = LINEAR_LIMIT;
                break;
            case Sensor.TYPE_GYROSCOPE:
                limit = GYROSCOPE_LIMIT;
                break;
            case Sensor.TYPE_ACCELEROMETER:
                // The raw accelerometer includes gravity. Compare it with a running estimate.
                if (!hasGravity) {
                    gravityX = x;
                    gravityY = y;
                    gravityZ = z;
                    hasGravity = true;
                    return;
                }
                x -= gravityX;
                y -= gravityY;
                z -= gravityZ;
                gravityX += .12f * x;
                gravityY += .12f * y;
                gravityZ += .12f * z;
                limit = ACCELEROMETER_LIMIT;
                break;
            default:
                return;
        }
        if (x * x + y * y + z * z > limit * limit) {
            quietAfter = SystemClock.elapsedRealtime() + SETTLE_MS;
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}

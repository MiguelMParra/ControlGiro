package br.com.miguel.controlgiro;

import android.app.Activity;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * Diagnóstico experimental de movimento usando SOMENTE o acelerômetro.
 * Não é um giroscópio real: a rotação em torno do vetor da gravidade (yaw)
 * não pode ser observada por este sensor sozinho.
 */
public class MainActivity extends Activity implements SensorEventListener {
    private SensorManager sensorManager;
    private Sensor accelerometer;

    private TextView statusText, frequencyText, rawText, gravityText;
    private TextView linearText, tiltText, rateText, noteText, calibrationText;

    private final float[] gravity = new float[3];
    private final float[] previousGravityUnit = new float[3];
    private final float[] linear = new float[3];
    private final float[] angular = new float[3];
    private boolean hasGravity = false;
    private boolean hasPreviousGravity = false;
    private boolean calibrated = false;
    private long previousTimestamp = 0L;
    private long firstTimestamp = 0L;
    private long lastUiUpdate = 0L;
    private long sampleCount = 0L;
    private float frequencyHz = 0f;
    private float zeroX = 0f, zeroY = 0f, zeroZ = 0f;
    private float pitchZero = 0f, rollZero = 0f;

    private static final float LOW_PASS_ALPHA = 0.88f;
    private static final float DEAD_ZONE_DPS = 2.5f;
    private static final float RAD_TO_DEG = (float) (180.0 / Math.PI);

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        buildInterface();
        if (accelerometer == null) {
            statusText.setText("ERRO: acelerômetro não encontrado neste aparelho.");
            statusText.setTextColor(0xFFB3261E);
        } else {
            statusText.setText("Acelerômetro encontrado: " + accelerometer.getName());
        }
    }

    private void buildInterface() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(18), dp(18), dp(24));
        page.setBackgroundColor(0xFFF4F6F8);
        scroll.addView(page);

        TextView title = text("ControlGiro — diagnóstico", 24, true);
        page.addView(title);
        page.addView(text("Protótipo experimental para Moto E7 Plus", 14, false));
        statusText = text("Procurando acelerômetro...", 14, true);
        statusText.setPadding(0, dp(12), 0, dp(12));
        page.addView(statusText);

        page.addView(section("LEITURA DO SENSOR"));
        frequencyText = addValue(page, "Frequência", "-- Hz");
        rawText = addValue(page, "Aceleração bruta (m/s²)", "X: --    Y: --    Z: --");
        gravityText = addValue(page, "Gravidade estimada (m/s²)", "X: --    Y: --    Z: --");
        linearText = addValue(page, "Movimento linear estimado (m/s²)", "X: --    Y: --    Z: --");

        page.addView(section("ORIENTAÇÃO E ROTAÇÃO ESTIMADAS"));
        tiltText = addValue(page, "Inclinação em relação à calibração", "Pitch: --°    Roll: --°");
        rateText = addValue(page, "Velocidade angular parcial estimada", "X: --    Y: --    Z: -- °/s");
        calibrationText = addValue(page, "Calibração", "Ainda não calibrado");

        Button calibrate = new Button(this);
        calibrate.setText("Calibrar posição atual");
        calibrate.setAllCaps(false);
        calibrate.setOnClickListener(v -> calibrateNow());
        page.addView(calibrate, new LinearLayout.LayoutParams(-1, dp(52)));

        Button reset = new Button(this);
        reset.setText("Zerar estatísticas");
        reset.setAllCaps(false);
        reset.setOnClickListener(v -> resetStats());
        page.addView(reset, new LinearLayout.LayoutParams(-1, dp(48)));

        noteText = text("IMPORTANTE: o acelerômetro não mede giro diretamente. Este teste estima apenas a parte da rotação que muda a direção da gravidade. A rotação em torno da gravidade (yaw) não pode ser determinada por este sensor sozinho. Movimentos muito rápidos também podem confundir gravidade e aceleração.", 13, false);
        noteText.setPadding(0, dp(14), 0, 0);
        page.addView(noteText);

        TextView footer = text("Deixe o aparelho parado por alguns segundos e toque em Calibrar. Depois teste devagar, rápido e nas duas posições de uso.", 13, false);
        footer.setPadding(0, dp(12), 0, 0);
        page.addView(footer);
        setContentView(scroll);
    }

    private TextView section(String value) {
        TextView t = text(value, 13, true);
        t.setTextColor(0xFF1769AA);
        t.setPadding(0, dp(18), 0, dp(6));
        return t;
    }

    private TextView addValue(LinearLayout parent, String label, String value) {
        TextView t = text(label + "\n" + value, 15, false);
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        t.setBackgroundColor(0xFFFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);
        parent.addView(t, lp);
        return t;
    }

    private TextView text(String value, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(0xFF18212B);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (accelerometer != null) {
            sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        sensorManager.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        long now = event.timestamp;
        float dt = previousTimestamp == 0L ? 0f : (now - previousTimestamp) / 1_000_000_000f;
        previousTimestamp = now;
        if (firstTimestamp == 0L) firstTimestamp = now;
        sampleCount++;
        if (now - firstTimestamp > 1_000_000_000L) {
            frequencyHz = sampleCount / ((now - firstTimestamp) / 1_000_000_000f);
        }

        float ax = event.values[0], ay = event.values[1], az = event.values[2];
        if (!hasGravity) {
            gravity[0] = ax; gravity[1] = ay; gravity[2] = az;
            hasGravity = true;
        } else {
            gravity[0] = LOW_PASS_ALPHA * gravity[0] + (1f - LOW_PASS_ALPHA) * ax;
            gravity[1] = LOW_PASS_ALPHA * gravity[1] + (1f - LOW_PASS_ALPHA) * ay;
            gravity[2] = LOW_PASS_ALPHA * gravity[2] + (1f - LOW_PASS_ALPHA) * az;
        }
        linear[0] = ax - gravity[0];
        linear[1] = ay - gravity[1];
        linear[2] = az - gravity[2];

        float gLen = length(gravity[0], gravity[1], gravity[2]);
        if (gLen > 0.001f) {
            float gx = gravity[0] / gLen;
            float gy = gravity[1] / gLen;
            float gz = gravity[2] / gLen;
            if (hasPreviousGravity && dt > 0.001f && dt < 0.15f) {
                // g x dg fornece somente a componente angular perpendicular à gravidade.
                float dx = (gx - previousGravityUnit[0]) / dt;
                float dy = (gy - previousGravityUnit[1]) / dt;
                float dz = (gz - previousGravityUnit[2]) / dt;
                angular[0] = -(previousGravityUnit[1] * dz - previousGravityUnit[2] * dy) * RAD_TO_DEG;
                angular[1] = -(previousGravityUnit[2] * dx - previousGravityUnit[0] * dz) * RAD_TO_DEG;
                angular[2] = -(previousGravityUnit[0] * dy - previousGravityUnit[1] * dx) * RAD_TO_DEG;
                applyDeadZone(angular);
            } else {
                angular[0] = angular[1] = angular[2] = 0f;
            }
            previousGravityUnit[0] = gx;
            previousGravityUnit[1] = gy;
            previousGravityUnit[2] = gz;
            hasPreviousGravity = true;
        }

        if (now - lastUiUpdate >= 50_000_000L) {
            lastUiUpdate = now;
            updateInterface(ax, ay, az);
        }
    }

    private void applyDeadZone(float[] values) {
        for (int i = 0; i < 3; i++) {
            if (Math.abs(values[i]) < DEAD_ZONE_DPS) values[i] = 0f;
        }
    }

    private float length(float x, float y, float z) {
        return (float) Math.sqrt(x*x + y*y + z*z);
    }

    private void updateInterface(float ax, float ay, float az) {
        frequencyText.setText(String.format(Locale.US, "Frequência\n%.1f Hz", frequencyHz));
        rawText.setText(String.format(Locale.US, "Aceleração bruta (m/s²)\nX: %7.2f    Y: %7.2f    Z: %7.2f", ax, ay, az));
        gravityText.setText(String.format(Locale.US, "Gravidade estimada (m/s²)\nX: %7.2f    Y: %7.2f    Z: %7.2f", gravity[0], gravity[1], gravity[2]));
        linearText.setText(String.format(Locale.US, "Movimento linear estimado (m/s²)\nX: %7.2f    Y: %7.2f    Z: %7.2f", linear[0], linear[1], linear[2]));

        float pitch = (float) Math.atan2(-gravity[0], Math.sqrt(gravity[1]*gravity[1] + gravity[2]*gravity[2])) * RAD_TO_DEG;
        float roll = (float) Math.atan2(gravity[1], gravity[2]) * RAD_TO_DEG;
        if (calibrated) {
            pitch = wrapDegrees(pitch - pitchZero);
            roll = wrapDegrees(roll - rollZero);
        }
        tiltText.setText(String.format(Locale.US, "Inclinação em relação à calibração\nPitch: %7.1f°    Roll: %7.1f°", pitch, roll));
        rateText.setText(String.format(Locale.US, "Velocidade angular parcial estimada (°/s)\nX: %7.1f    Y: %7.1f    Z: %7.1f", angular[0]-zeroX, angular[1]-zeroY, angular[2]-zeroZ));
    }

    private float wrapDegrees(float value) {
        while (value > 180f) value -= 360f;
        while (value < -180f) value += 360f;
        return value;
    }

    private void calibrateNow() {
        if (!hasGravity) return;
        float pitch = (float) Math.atan2(-gravity[0], Math.sqrt(gravity[1]*gravity[1] + gravity[2]*gravity[2])) * RAD_TO_DEG;
        float roll = (float) Math.atan2(gravity[1], gravity[2]) * RAD_TO_DEG;
        pitchZero = pitch;
        rollZero = roll;
        zeroX = angular[0]; zeroY = angular[1]; zeroZ = angular[2];
        calibrated = true;
        calibrationText.setText("Calibração\nPosição atual definida como referência");
    }

    private void resetStats() {
        firstTimestamp = 0L;
        sampleCount = 0L;
        frequencyHz = 0f;
        previousTimestamp = 0L;
        hasPreviousGravity = false;
        calibrationText.setText("Calibração\nEstatísticas zeradas; referência mantida");
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // Não há ação necessária para este diagnóstico.
    }
}

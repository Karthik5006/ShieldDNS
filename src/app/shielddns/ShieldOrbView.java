package app.shielddns;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * Custom animated Cyber-Glass Shield Orb button.
 * Renders concentric pulsing protection rings and a crisp vector shield icon.
 * Automatically stops animating when detached or paused to preserve battery.
 */
public final class ShieldOrbView extends View {

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shieldPath = new Path();
    private final Path checkPath = new Path();

    private boolean isProtected = false;
    private float pulsePhase = 0f;
    private boolean animating = false;

    private final Runnable pulseTick = new Runnable() {
        @Override
        public void run() {
            if (!animating || !isProtected) return;
            pulsePhase = (pulsePhase + 0.018f) % 1.0f;
            invalidate();
            postDelayed(this, 33); // ~30fps gentle pulse, zero GPU strain
        }
    };

    public ShieldOrbView(Context context) {
        super(context);
        ringPaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setProtected(boolean active) {
        this.isProtected = active;
        if (active && isAttachedToWindow()) {
            startPulse();
        } else {
            stopPulse();
        }
        invalidate();
    }

    public void startPulse() {
        if (!animating && isProtected) {
            animating = true;
            removeCallbacks(pulseTick);
            post(pulseTick);
        }
    }

    public void stopPulse() {
        animating = false;
        removeCallbacks(pulseTick);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (isProtected) startPulse();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPulse();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float baseR = Math.min(w, h) * 0.34f;

        if (isProtected) {
            // Soft outer radial aura
            glowPaint.setShader(new RadialGradient(
                    cx, cy, baseR * 1.45f,
                    new int[]{0x4410B981, 0x1510B981, 0x0010B981},
                    new float[]{0.35f, 0.72f, 1.0f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, baseR * 1.45f, glowPaint);

            // Expanding subtle radar ring
            float ringR = baseR * (1.02f + pulsePhase * 0.40f);
            int alpha = (int) ((1.0f - pulsePhase) * 120);
            ringPaint.setColor((alpha << 24) | 0x0034D399);
            ringPaint.setStrokeWidth(3f);
            canvas.drawCircle(cx, cy, ringR, ringPaint);

            // Inner orb gradient
            orbPaint.setShader(new RadialGradient(
                    cx - baseR * 0.25f, cy - baseR * 0.30f, baseR * 1.35f,
                    new int[]{0xFF34D399, 0xFF10B981, 0xFF047857},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, baseR, orbPaint);

            strokePaint.setColor(0xFF6EE7B7);
            strokePaint.setStrokeWidth(4f);
            canvas.drawCircle(cx, cy, baseR, strokePaint);
        } else {
            // Sleek idle obsidian orb
            orbPaint.setShader(new RadialGradient(
                    cx - baseR * 0.2f, cy - baseR * 0.2f, baseR * 1.3f,
                    new int[]{0xFF1E293B, 0xFF111827, 0xFF0B111D},
                    new float[]{0f, 0.65f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, baseR, orbPaint);

            strokePaint.setColor(0xFF334155);
            strokePaint.setStrokeWidth(4f);
            canvas.drawCircle(cx, cy, baseR, strokePaint);
        }

        // Vector Shield Emblem inside orb
        float s = baseR * 0.48f;
        shieldPath.reset();
        shieldPath.moveTo(cx, cy - s);
        shieldPath.lineTo(cx + s * 0.82f, cy - s * 0.62f);
        shieldPath.lineTo(cx + s * 0.82f, cy + s * 0.05f);
        shieldPath.quadTo(cx + s * 0.78f, cy + s * 0.72f, cx, cy + s * 1.02f);
        shieldPath.quadTo(cx - s * 0.78f, cy + s * 0.72f, cx - s * 0.82f, cy + s * 0.05f);
        shieldPath.lineTo(cx - s * 0.82f, cy - s * 0.62f);
        shieldPath.close();

        iconPaint.setColor(isProtected ? 0xFF06281E : 0xFF94A3B8);
        iconPaint.setStrokeWidth(baseR * 0.085f);
        canvas.drawPath(shieldPath, iconPaint);

        if (isProtected) {
            // Crisp checkmark inside shield
            checkPath.reset();
            checkPath.moveTo(cx - s * 0.34f, cy + s * 0.02f);
            checkPath.lineTo(cx - s * 0.06f, cy + s * 0.30f);
            checkPath.lineTo(cx + s * 0.38f, cy - s * 0.24f);
            canvas.drawPath(checkPath, iconPaint);
        } else {
            // Power line inside shield when paused
            canvas.drawLine(cx, cy - s * 0.32f, cx, cy + s * 0.32f, iconPaint);
        }
    }
}

package app.shielddns;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.View;

/** Single, static power control. The face and the central symbol both change on connection. */
public final class ShieldOrbView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable power,shield;
    private boolean active;

    public ShieldOrbView(Context context) {
        super(context);
        setFocusable(true);
        setClickable(true);
        power=context.getDrawable(R.drawable.power).mutate();
        shield=context.getDrawable(R.drawable.shield).mutate();
        power.setTint(UiTheme.BG_ROOT);
        shield.setTint(UiTheme.TEXT_PRIMARY);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }

    public void setProtected(boolean enabled) {
        if (active!=enabled) {
            active=enabled;
            invalidate();
        }
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float scale=Math.min(getWidth(),getHeight())/232f;
        canvas.translate(getWidth()/2f,getHeight()/2f);
        canvas.scale(scale,scale);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(UiTheme.BORDER_MODAL);
        paint.setStrokeWidth(0.85f);
        canvas.drawCircle(0,0,83,paint);
        canvas.save();
        for (int i=0;i<72;i++) {
            boolean major=i%6==0;
            paint.setStrokeWidth(major?1.65f:1.1f);
            paint.setColor(major || active ? UiTheme.TEXT_PRIMARY : UiTheme.BORDER_MODAL);
            if (i==0) canvas.drawCircle(0,-98,2,paint);
            else canvas.drawLine(0,-94,0,major?-103:-98,paint);
            canvas.rotate(5);
        }
        canvas.restore();
        if (isPressed()) canvas.scale(.95f,.95f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(active?UiTheme.BG_CARD:UiTheme.TEXT_PRIMARY);
        canvas.drawCircle(0,0,70,paint);
        if (active || isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2);
            paint.setColor(UiTheme.TEXT_PRIMARY);
            canvas.drawCircle(0,0,isFocused()?78:70,paint);
        }
        Drawable glyph=active?shield:power;
        glyph.setBounds(-29,-29,29,29);
        glyph.draw(canvas);
    }
}

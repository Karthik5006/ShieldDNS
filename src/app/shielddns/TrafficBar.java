package app.shielddns;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

final class TrafficBar extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] colors = { UiTheme.TEXT_PRIMARY, UiTheme.TEXT_SECONDARY, UiTheme.BORDER_MODAL };
    private final long[] values = new long[3];

    TrafficBar(Context context) { super(context); }

    void update(long blocked, long allowed, long cached) {
        values[0]=blocked;
        values[1]=allowed;
        values[2]=cached;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float h = getHeight(), x = 0;
        float total = values[0]+values[1]+values[2];
        paint.setColor(UiTheme.BORDER_MODAL);
        canvas.drawRoundRect(0,0,getWidth(),h,h/2,h/2,paint);
        if (total==0) return;
        for (int i=0;i<3;i++) {
            if (values[i]==0) continue;
            float end = x+getWidth()*(values[i]/total);
            paint.setColor(colors[i]);
            canvas.drawRoundRect(x,0,end,h,h/2,h/2,paint);
            x=end;
        }
    }
}

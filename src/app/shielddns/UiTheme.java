package app.shielddns;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.TextView;

/**
 * Centralized design tokens and reusable styled components.
 */
public final class UiTheme {

    public static final int BG_ROOT = 0xFF090D14;
    public static final int BG_CARD = 0xFF111826;
    public static final int BG_ELEVATED = 0xFF192336;
    public static final int BG_MODAL = 0xFF121A2A;
    public static final int DIVIDER = 0xFF1D283A;

    public static final int EMERALD = 0xFF10B981;
    public static final int RED = 0xFFF43F5E;
    public static final int SKY = 0xFF38BDF8;
    public static final int AMBER = 0xFFF59E0B;

    public static final int TEXT_PRIMARY = 0xFFF3F6FA;
    public static final int TEXT_SECONDARY = 0xFF8B99AF;
    public static final int BORDER = 0xFF1F2B40;
    public static final int BORDER_MODAL = 0xFF2B3B55;

    private UiTheme() {}

    public static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable rounded(Context ctx, int fill, int radiusDp, int stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) gd.setStroke(dp(ctx, 1), stroke);
        return gd;
    }

    public static TextView badge(Context ctx, String text, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3));
        tv.setBackground(rounded(ctx, BG_ROOT, 8, color));
        return tv;
    }

    public static TextView button(Context ctx, String text, int fg, int bg, int stroke) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(fg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 16), dp(ctx, 11), dp(ctx, 16), dp(ctx, 11));
        tv.setBackground(rounded(ctx, bg, 12, stroke));
        return tv;
    }

    public static EditText input(Context ctx, String hint, String value) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setText(value);
        et.setHintTextColor(TEXT_SECONDARY);
        et.setTextColor(TEXT_PRIMARY);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setSingleLine(true);
        et.setBackground(rounded(ctx, BG_ROOT, 10, BORDER));
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        return et;
    }

    public static View horizontalDivider(Context ctx) {
        View v = new View(ctx);
        v.setBackgroundColor(DIVIDER);
        return v;
    }

    public static Dialog modal(Context ctx, View contentView) {
        Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(contentView);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = (int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.90f);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }
}

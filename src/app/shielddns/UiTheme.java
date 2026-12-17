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

    static int BG_ROOT,BG_CARD,BG_ELEVATED,BG_MODAL,DIVIDER;
    static int TEXT_PRIMARY,TEXT_SECONDARY,BORDER,BORDER_MODAL;
    static final String[] MODES={"Black","Dark","Light"};

    static int mode(Context c) {
        return c.getSharedPreferences("appearance",0).getInt("mode",0);
    }

    static void apply(android.app.Activity activity) {
        int mode=mode(activity);
        boolean day=mode==2;
        activity.setTheme(day?R.style.DayTheme:R.style.AppTheme);
        BG_ROOT=day?0xffffffff:mode==0?0xff000000:0xff181818;
        BG_CARD=day?0xfff6f6f6:mode==0?0xff101010:0xff242424;
        BG_ELEVATED=day?0xffe8e8e8:mode==0?0xff222222:0xff363636;
        BG_MODAL=day?0xffffffff:mode==0?0xff151515:0xff292929;
        TEXT_PRIMARY=day?0xff101010:mode==0?0xfffafafa:0xffeeeeee;
        TEXT_SECONDARY=day?0xff595959:0xffaaaaaa;
        BORDER=day?0xffdedede:mode==0?0xff252525:0xff383838;
        DIVIDER=BORDER;
        BORDER_MODAL=day?0xffbcbcbc:mode==0?0xff484848:0xff626262;
    }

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
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3));
        tv.setBackground(rounded(ctx, (color & 0xffffff) | 0x19000000, 8, 0));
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
        tv.setMinHeight(dp(ctx, 48));
        tv.setFocusable(true);
        tv.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf((TEXT_PRIMARY & 0xffffff) | 0x30000000), rounded(ctx, bg, 12, stroke), null));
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
        et.setMinHeight(dp(ctx, 48));
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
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
            dialog.getWindow().setLayout(Math.min(width, dp(ctx, 480)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }
}

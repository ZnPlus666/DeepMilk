package studio.deepsink.study;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import static studio.deepsink.study.Ui.*;

final class UsageSheet extends Dialog {
    private final Context c;
    private final Colors skin;
    private final int muted, secondary;
    private final LinearLayout panel, card;
    private final View shade;
    private boolean closing;
    private int rows;

    private final ChatStore.Session session;
    private final Runnable refreshUsage;

    private final java.util.concurrent.ExecutorService reader;
    private java.util.concurrent.Future<?> scan;
    private final long turn;
    private long replies = -1;

    UsageSheet(Context context, ReplyUsage u, ChatStore.Session session,long turn,
               java.util.concurrent.ExecutorService reader) {
        super(context);
        c = context;
        this.session = session;
        this.reader = reader;
        this.turn = turn;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        skin = colors(c);
        muted = skin.dark ? skin.hint : 0xff808080;
        secondary = skin.dark ? 0xffcecece : 0xff555555;
        int w = c.getResources().getConfiguration().screenWidthDp;
        shade = new View(c);
        panel = column();
        var bg = round(c,skin.dark ? 0xff181818 : 0xfff8f8f8,24,0);
        float r = dp(c,24);
        bg.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        panel.setBackground(bg);
        panel.setClipToOutline(true);
        FrameLayout handle = new FrameLayout(c);
        View line = new View(c);
        line.setBackground(round(c,skin.dark ? 0xff525252 : 0xffd3d3d3,3,0));
        var lp = frame(c,36,5,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        lp.topMargin = dp(c,6);
        handle.addView(line,lp);
        panel.addView(handle,linear(c,MATCH,40));
        ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = column();
        int inset = dp(c,w<360 ? 10:16);
        body.setPadding(inset,0,inset,dp(c,32));
        LinearLayout header = horizontal();
        header.setPadding(inset,0,inset,0);
        ImageView icon = new ImageView(c);
        icon.setImageResource(R.drawable.ic_usage_outline_20);
        icon.setColorFilter(skin.ink);
        header.addView(icon,linear(c,20,20));
        TextView name = label(t("本轮消耗额度"),15,skin.ink,true);
        name.setPadding(dp(c,4),0,0,0);
        header.addView(name,new LinearLayout.LayoutParams(0,WRAP,1));
        TextView total = label(money(u.total()),21,skin.ink,true);
        total.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        total.setLetterSpacing(.025f);
        header.addView(total,new LinearLayout.LayoutParams(0,dp(c,34),1.14f));
        fit(total,12,21);
        body.addView(header,linear(c,MATCH,40));
        LinearLayout subtitle = horizontal();
        subtitle.setPadding(inset,0,inset,0);
        TextView period = label(u.hitRate()<=0 ? "" : t(u.peak() ? "按「高峰时段」价格计算" : "按「空闲时段」价格计算"),14,muted,false);
        TextView runningTotal = label("",14,muted,false);
        runningTotal.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        period.setMaxLines(1);
        runningTotal.setMaxLines(1);
        subtitle.addView(period,new LinearLayout.LayoutParams(0,MATCH,45));
        subtitle.addView(runningTotal,new LinearLayout.LayoutParams(0,MATCH,55));
        body.addView(subtitle,linear(c,MATCH,25));
        // Fit both labels to the same font size, including narrow screens and long totals.
        subtitle.addOnLayoutChangeListener((v,l,t,right,b,ol,ot,or,ob) -> fitPair(period,runningTotal));
        card = column();
        card.setBackground(round(c,skin.card,22,0));
        int pad = dp(c,w<360 ? 14:28);
        card.setPadding(pad,dp(c,22),pad,dp(c,22));
        var params = linear(c,MATCH,WRAP);
        params.topMargin = dp(c,16);
        body.addView(card,params);
        if (u.hit() >= 0) {
            section(t("输入"),t("缓存命中"),u.hit(),u.hitRate(),w);
            section(t("输入"),t("缓存未命中"),u.miss(),u.missRate(),w);
        } else if (u.input()>=0) section(t("输入"),"",u.input(),0,w);
        if (u.output()>=0) section(t("输出"),"",u.output(),u.outputRate(),w);
        LinearLayout extras = column();
        extras.setPadding(inset,dp(c,10),inset,0);
        body.addView(extras,linear(c,MATCH,WRAP));
        refreshUsage = () -> {
            ExtraUsage.Summary totals = session.extras.through(turn);
            extras.removeAllViews();
            runningTotal.setText(t("截至本轮总金额")+" "+money(totals.total(replies)));
            fitPair(period,runningTotal);
            extra(extras,"记忆",totals.memory(),!session.notes.memory().trim().isEmpty());
            extra(extras,"上下文压缩",totals.compression(),session.compaction!=null);
            extras.setVisibility(extras.getChildCount()>0 ? View.VISIBLE : View.GONE);
        };
        int pct = u.percent();
        if (pct >= 0) {
            LinearLayout foot = horizontal();
            foot.setGravity(Gravity.CENTER);
            foot.addView(new View(c) {
                final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas) {
                    float d = dp(c,2);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(d);
                    p.setColor(skin.dark ? 0xff444444 : 0xffd6d6d6);
                    canvas.drawCircle(getWidth()/2f,getHeight()/2f,getWidth()/2f-d,p);
                    p.setColor(muted);
                    canvas.drawArc(d,d,getWidth()-d,getHeight()-d,-90,pct*3.6f,false,p);
                }
            },linear(c,19,19));
            TextView info = label(AppLanguage.format("截至本轮，对话长度已用 %1$d%%",pct),13,skin.hint,true);
            info.setPadding(dp(c,7),0,0,0);
            foot.addView(info,linear(c,WRAP,WRAP));
            var space = linear(c,MATCH,35);
            space.topMargin = dp(c,12);
            body.addView(foot,space);
        }
        scroll.addView(body);
        panel.addView(scroll,linear(c,MATCH,WRAP));
        setContentView(new SheetHost(scroll));
        setCanceledOnTouchOutside(true);
    }

    // Observe the whole stream, including when ScrollView has requested exclusive
    // touch handling. Transfer it exactly once when a downward pull reaches the top.
    private final class SheetHost extends FrameLayout {
        private final ScrollView scroll;
        private final UsageSheetDrag drag;
        private VelocityTracker velocity;
        private int pointer;

        SheetHost(ScrollView scroll) {
            super(c);
            this.scroll = scroll;
            drag = new UsageSheetDrag(ViewConfiguration.get(c).getScaledTouchSlop(), dp(c,700));
            shade.setBackgroundColor(0x4d000000);
            shade.setOnClickListener(v -> cancel());
            shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(shade,frame(c,MATCH,MATCH,Gravity.FILL));
            panel.setClickable(true);
            panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(panel,frame(c,MATCH,WRAP,Gravity.BOTTOM));
        }

        private void reset() {
            if (velocity != null) velocity.recycle();
            velocity = null;
        }

        @Override protected void onDetachedFromWindow() {
            reset();
            super.onDetachedFromWindow();
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            if (closing) return true;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                reset();
                float local = event.getY() - panel.getY();
                if (local >= 0) {
                    panel.animate().cancel();
                    velocity = VelocityTracker.obtain();
                    pointer = event.getPointerId(0);
                    drag.begin(event.getX(),event.getY(),panel.getTranslationY(),local < scroll.getTop());
                }
            }
            if (velocity == null) return super.dispatchTouchEvent(event);
            velocity.addMovement(event);
            int i = event.findPointerIndex(pointer);
            if (action == MotionEvent.ACTION_POINTER_UP && i == event.getActionIndex()) {
                int next = i == 0 ? 1 : 0;
                pointer = event.getPointerId(next);
                drag.rebase(event.getX(next),event.getY(next),panel.getTranslationY());
                velocity.clear();
            } else if (action == MotionEvent.ACTION_MOVE && i >= 0) {
                boolean owned = drag.dragging;
                float offset = drag.move(event.getX(i),event.getY(i),scroll.getScrollY());
                if (drag.dragging) {
                    if (!owned) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                    position(offset);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                velocity.computeCurrentVelocity(1000);
                float speed = velocity.getYVelocity(pointer);
                reset();
                if (action == MotionEvent.ACTION_UP &&
                        drag.shouldClose(panel.getTranslationY(),panel.getHeight(),speed)) {
                    close(speed);
                } else if (panel.getTranslationY() != 0) {
                    settle(0,200);
                }
            }
            return drag.dragging || super.dispatchTouchEvent(event);
        }
    }

    private void position(float offset) {
        float height = Math.max(1,panel.getHeight());
        panel.setTranslationY(Math.min(height,offset));
        shade.setAlpha(1f - panel.getTranslationY()/height);
    }

    private void settle(float target, long duration) {
        panel.animate().cancel();
        var animation = panel.animate().translationY(target).setDuration(duration)
                .setInterpolator(EASE_OUT).setUpdateListener(a -> {
                    if (panel.getHeight() > 0)
                        shade.setAlpha(Math.max(0,1f - panel.getTranslationY()/panel.getHeight()));
                });
        if (closing) animation.withEndAction(() -> super.dismiss());
        animation.start();
    }

    private void extra(LinearLayout parent,String label,ExtraUsage.Totals totals,boolean existing) {
        if (!totals.shown(existing)) return;
        boolean missing = existing && totals.calls()==0;
        String calls = missing ? "—" : totals.calls()==1 ? t("1 次") : AppLanguage.format("%1$d 次",totals.calls());
        String tokens = missing || totals.tokens()<0 ? "—" : String.format(Locale.US,"%,d tokens",totals.tokens());
        LinearLayout row = horizontal();
        String[] values = {t(label),calls,tokens,missing ? "—" : money(totals.cost())};
        float[] weights = {AppLanguage.isEnglish() ? 1.32f : .98f,.72f,1.36f,1.36f};
        for (int i=0;i<values.length;i++) {
            TextView item=label(values[i],13,i==0 ? skin.ink:secondary,i==0);
            item.setGravity((i==0 ? Gravity.START:Gravity.END)|Gravity.CENTER_VERTICAL);
            fit(item,9,13);
            row.addView(item,new LinearLayout.LayoutParams(0,MATCH,weights[i]));
        }
        parent.addView(row,linear(c,MATCH,30));
    }
    private void fitPair(TextView left,TextView right) {
        if (left.getWidth()<=0 || right.getWidth()<=0) return;
        Paint measure = new Paint(left.getPaint());
        float size = dp(c,14);
        measure.setTextSize(size);
        float factor = Math.min(1f,Math.min((left.getWidth()-dp(c,3))/Math.max(1f,measure.measureText(left.getText().toString())),
                (right.getWidth()-dp(c,3))/Math.max(1f,measure.measureText(right.getText().toString()))));
        for (TextView view : new TextView[]{left,right}) {
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,size*factor);
        }
    }

    @Override protected void onStop() {
        panel.animate().cancel();
        if (scan!=null) scan.cancel(true);
        if (session.usageChanged==refreshUsage) session.usageChanged=null;
        super.onStop();
    }
    private void section(String type,String cache,int count,int rate,int width) {
        int left = width<360 ? 82:106;
        if (rows++ > 0) {
            View divider = new View(c);
            divider.setBackgroundColor(skin.border);
            var lp = linear(c,MATCH,1);
            lp.leftMargin = dp(c,left);
            lp.topMargin = lp.bottomMargin = dp(c,16);
            card.addView(divider,lp);
        }
        LinearLayout row = horizontal();
        row.setGravity(Gravity.TOP);
        LinearLayout category = column();
        category.addView(label(type,14,skin.ink,true),linear(c,MATCH,25));
        if (!cache.isEmpty()) category.addView(label(cache,14,muted,false),linear(c,MATCH,WRAP));
        row.addView(category,linear(c,left,WRAP));
        LinearLayout details = column();
        detail(details,t("单价"),rate==0 ? "—" : ReplyUsage.decimal(rate,2)+t(" 元 / 百万 tokens"));
        detail(details,t("用量"),String.format(Locale.US,"%,d tokens",count));
        detail(details,t("金额"),rate==0 ? "—" : money((long)count*rate));
        row.addView(details,new LinearLayout.LayoutParams(0,WRAP,1));
        card.addView(row,linear(c,MATCH,WRAP));
    }
    private void detail(LinearLayout details,String title,String value) {
        LinearLayout row = horizontal();
        TextView key = label(title,14,muted,false);
        row.addView(key,linear(c,WRAP,WRAP));
        TextView amount = label(value,14,secondary,false);
        amount.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        amount.setPadding(dp(c,4),0,0,0);
        amount.setLetterSpacing(.035f);
        row.addView(amount,new LinearLayout.LayoutParams(0,MATCH,1));
        fit(amount,9,14);
        details.addView(row,linear(c,MATCH,28));
    }
    private static String t(String s) { return AppLanguage.text(s); }
    private static String money(long v) { return v<0 ? "—" : ReplyUsage.decimal(v,8)+t(" 元"); }
    private TextView label(String s,int size,int color,boolean bold) {
        TextView v = text(c,s,size,color,bold);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private void fit(TextView v,int min,int max) {
        v.setMaxLines(1);
        if (Build.VERSION.SDK_INT>=26)
            v.setAutoSizeTextTypeUniformWithConfiguration(min,max,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        else v.setTextSize(c.getResources().getConfiguration().screenWidthDp<360 ? min:max-2);
    }
    private LinearLayout column() {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    private LinearLayout horizontal() {
        LinearLayout v = new LinearLayout(c);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    @Override protected void onStart() {
        super.onStart();
        session.usageChanged=refreshUsage;
        refreshUsage.run();
        if (!reader.isShutdown()) {
            // Snapshot on the owner thread. Only the worker reads paged bodies.
            var snapshot=session.snapshotForWrite();
            scan=reader.submit(() -> {
                long sum=ExtraUsage.replyCosts(snapshot.messages,turn);
                if (!Thread.currentThread().isInterrupted()) panel.post(() -> {
                    if (session.usageChanged!=refreshUsage) return;
                    replies=sum;
                    refreshUsage.run();
                });
            });
        }
        Window window = getWindow();
        if (window == null) return;
        window.setWindowAnimations(0);
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.setLayout(MATCH,MATCH);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        closing = false;
        shade.setAlpha(0);
        panel.setTranslationY(dp(c,220));
        settle(0,230);
    }

    @Override public void dismiss() { close(0); }

    private void close(float speed) {
        if (closing) return;
        if (!isShowing() || !panel.isAttachedToWindow()) { super.dismiss(); return; }
        closing = true;
        float remaining = Math.max(0,panel.getHeight()-panel.getTranslationY());
        float millis = 220f * remaining / Math.max(1,panel.getHeight());
        if (speed > 0) millis = Math.min(millis,1000f*remaining/speed);
        settle(panel.getHeight(),Math.max(90,Math.round(millis)));
    }
}

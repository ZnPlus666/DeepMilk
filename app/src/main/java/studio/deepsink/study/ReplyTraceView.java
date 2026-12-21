package studio.deepsink.study;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static studio.deepsink.study.ReplySources.field;
import static studio.deepsink.study.Ui.*;

final class ReplyTraceView extends LinearLayout {
    private static final int EXPANSION_DURATION = 220;
    private final Colors skin;
    private final Consumer<List<ReplySources.Source>> openSources;
    private final Consumer<String> openUrl;
    private final ChatMarkdown markdown;
    private final boolean milkWording;
    private ThoughtDisplay thoughtDisplay;
    private final LinearLayout header;
    private final TextView title;
    private final ImageView arrow;
    private final LinearLayout body;
    private final ReplyTimeline timeline = new ReplyTimeline();
    private final Map<ReplyTimeline.Step, LinearLayout> rows = new LinkedHashMap<>();
    private ValueAnimator expansion;
    private boolean live;
    private boolean thinking;
    private boolean expanded = true;
    private boolean deferredSteps;
    private boolean answerStarted;
    private ReplyTimeline.Step activeThought;
    private final Runnable cycleQueries = new Runnable() {
        @Override public void run() {
            if (!live || !expanded || !isAttachedToWindow()) return;
            for (ReplyTimeline.Step step : timeline.steps) {
                if (step.action.equals("search") && step.isPending()) renderTool(step, true);
            }
            postDelayed(this, 2000);
        }
    };

    ReplyTraceView(Context context, Consumer<List<ReplySources.Source>> openSources, Consumer<String> openUrl,
                   ChatMarkdown markdown, boolean milkWording, ThoughtDisplay thoughtDisplay) {
        super(context);
        this.openSources = openSources;
        this.openUrl = openUrl;
        this.markdown = markdown;
        this.milkWording = milkWording;
        this.thoughtDisplay = thoughtDisplay;
        skin = colors(context);
        setOrientation(VERTICAL);
        header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView idea = icon(R.drawable.ds_think, skin.accentText);
        header.addView(idea, linear(context, 17, 17));
        title = new TextView(context) {
            private final Matrix movement = new Matrix();
            private final float band = dp(context, 44);
            private final LinearGradient shine = new LinearGradient(0, 0, band, 0,
                    new int[]{skin.hint, skin.accentText, skin.hint}, null, Shader.TileMode.CLAMP);
            @Override protected void onDraw(Canvas canvas) {
                if (live && getWidth() > 0) {
                    float offset = (SystemClock.uptimeMillis() % 2000) / 2000f;
                    movement.setTranslate((getWidth() + band) * offset - band, 0);
                    shine.setLocalMatrix(movement);
                    getPaint().setShader(shine);
                    postInvalidateOnAnimation();
                } else getPaint().setShader(null);
                super.onDraw(canvas);
            }
        };
        ChatFontSize.applySaved(title, 15);
        title.setTextColor(skin.hint);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLayout = linear(context, WRAP, WRAP);
        titleLayout.leftMargin = dp(context, 7);
        titleLayout.rightMargin = dp(context, 5);
        header.addView(title, titleLayout);
        arrow = icon(R.drawable.study_next, skin.hint);
        header.addView(arrow, linear(context, 15, 15));
        header.setOnClickListener(v -> {
            manualToggle.run();
            setExpanded(!expanded, true);
        });
        addView(header, linear(context, WRAP, 35));
        body = new LinearLayout(context) {
            private final Paint rail = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void dispatchDraw(Canvas canvas) {
                int lastY = -1;
                int firstY = -1;
                for (int i = 0; i < getChildCount(); i++) {
                    View row = getChildAt(i);
                    if (row.getVisibility() == VISIBLE) {
                        lastY = row.getTop() + dp(context, 16);
                        if (firstY < 0) firstY = lastY;
                    }
                }
                if (firstY >= 0 && lastY > firstY) {
                    rail.setColor(skin.border);
                    rail.setStrokeWidth(dp(context, 1));
                    float x = dp(context, 9);
                    canvas.drawLine(x, firstY, x, lastY, rail);
                }
                super.dispatchDraw(canvas);
            }
        };
        body.setOrientation(VERTICAL);
        addView(body, linear(context, MATCH, WRAP));
        reset();
    }

    void reset() {
        cancelExpansion();
        removeCallbacks(cycleQueries);
        timeline.clear();
        rows.clear();
        body.removeAllViews();
        live = thinking = false;
        expanded = true;
        answerStarted = false;
        deferredSteps = false;
        activeThought = null;
        arrow.animate().cancel();
        arrow.setRotation(90);
        title.setText("");
        setBody(true);
        setVisibility(GONE);
    }

    void setThoughtDisplay(ThoughtDisplay mode) {
        thoughtDisplay = mode;
        if (thinking) setExpanded(mode.initiallyExpanded(true,answerStarted),false);
    }

    void begin(boolean requestThinking, String previousReasoning, String previousCalls) {
        reset();
        live = true;
        thinking = requestThinking || !previousReasoning.isEmpty();
        setExpanded(thoughtDisplay.initiallyExpanded(thinking,false),false);
        timeline.restore(previousReasoning, previousCalls);
        renderSteps();
        updateHeader(false, false, 0);
        scheduleQueryCycle();
    }

    boolean isLive() { return live; }

    void showReasoning(String delta) {
        if (delta.isEmpty()) return;
        // Some endpoints stream reasoning even when the thinking switch was off.
        if (!thinking) {
            thinking = true;
            setExpanded(thoughtDisplay.initiallyExpanded(true,false),false);
        }
        activeThought = timeline.appendThought(delta);
        if (expanded) renderThought(activeThought);
        else deferredSteps = true;
        updateHeader(false, false, 0);
    }

    void showToolEvent(JSONObject event) {
        if (!live) return;
        if ("step_reasoning_done".equals(event.optString("type"))) {
            activeThought = null;
            return;
        }
        ReplyTimeline.Step step = timeline.updateCall(event.optJSONObject("call"));
        if (step == null) return;
        if (!deferredSteps) renderTool(step, false);
        updateHeader(false, false, 0);
    }

    void finish(String reasoning, String calls, long elapsed, boolean hasAnswer, boolean stopped) {
        boolean wasLive = live;
        live = false;
        activeThought = null;
        removeCallbacks(cycleQueries);
        if (!thinking && !reasoning.isEmpty()) {
            thinking = true;
            setExpanded(thoughtDisplay.initiallyExpanded(true,hasAnswer),false);
        }
        if (timeline.steps.isEmpty()) {
            timeline.restore(reasoning, calls);
            renderSteps();
        } else if (wasLive) renderSteps();
        if (thinking && thoughtDisplay.collapseOnAnswer(hasAnswer,answerStarted))
            setExpanded(false,wasLive);
        answerStarted |= hasAnswer;
        updateHeader(hasAnswer, stopped, elapsed);
    }

    private void renderSteps() {
        // Keep the model up to date while collapsed. Build the hidden text on demand.
        if (!expanded && timeline.steps.stream().anyMatch(ReplyTimeline.Step::isThinking)) {
            deferredSteps = true;
            return;
        }
        for (ReplyTimeline.Step step : timeline.steps) {
            if (step.isThinking()) renderThought(step);
            else renderTool(step, false);
        }
    }

    void refreshHeadingFontSize(ChatFontSize choice) {
        choice.apply(title, 15);
    }

    private void updateHeader(boolean hasAnswer, boolean stopped, long elapsed) {
        ReplyTimeline.Step last = timeline.last();
        boolean hasRows = deferredSteps || rows.values().stream().anyMatch(row -> row.getVisibility() == VISIBLE);
        setVisibility(hasRows || (thinking && live) ? VISIBLE : GONE);
        header.setVisibility(thinking ? VISIBLE : GONE);
        if (!thinking) return;
        String label = milkWording ? AppLanguage.text("开动奶脑") : AppLanguage.text("正在思考");
        if (hasAnswer) label = AppLanguage.format(milkWording ? "奶脑活动（用时 %1$d 秒）" : "已思考（用时 %1$d 秒）",
                Math.max(1, (elapsed + 500) / 1000));
        else if (stopped || !live) label = AppLanguage.text("已停止");
        else if (last != null && last.isPending()) label = switch (last.action) {
            case "search" -> AppLanguage.text("正在搜索网页");
            case "read_link" -> AppLanguage.text("正在阅读链接");
            default -> AppLanguage.text("正在浏览网页");
        };
        if (!label.contentEquals(title.getText())) {
            title.setText(label);
            header.setContentDescription(label + (expanded ? AppLanguage.text("，收起") : AppLanguage.text("，展开")));
        }
        title.invalidate();
    }

    private void renderThought(ReplyTimeline.Step step) {
        LinearLayout row = rows.get(step);
        ChatMessageText content;
        Context context = getContext();
        if (row == null) {
            row = makeRow(step);
            View dot = new View(context) {
                private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas) {
                    boolean pulse = live && activeThought == step;
                    double time = SystemClock.uptimeMillis() % 1500 / 1500d;
                    float size = pulse ? 3.1f + .8f * (float) Math.sin(time * Math.PI) : 2.6f;
                    brush.setColor(pulse ? skin.accentText : skin.hint);
                    canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, dp(context, size), brush);
                    if (pulse) postInvalidateOnAnimation();
                }
            };
            row.addView(dot, linear(context, 18, 22));
            content = new ChatMessageText(context);
            content.setChatFontSize(13);
            content.setTextColor(skin.hint);
            content.setLineSpacing(dp(context, 3), 1);
            LinearLayout contentColumn = new LinearLayout(context);
            contentColumn.setOrientation(VERTICAL);
            contentColumn.addView(content, linear(context, MATCH, WRAP));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, WRAP, 1);
            params.leftMargin = dp(context, 6);
            row.addView(contentColumn, params);
        } else content = (ChatMessageText) ((LinearLayout) row.getChildAt(1)).getChildAt(0);
        markdown.thought(content, step.thought.toString(), live);
        row.getChildAt(0).invalidate();
    }

    private void renderTool(ReplyTimeline.Step step, boolean animateQuery) {
        String action = step.action;
        boolean pending = live && step.isPending();
        LinearLayout row = rows.get(step);
        if (action.equals("read_link") && !pending) {
            if (row != null) row.setVisibility(GONE);
            return;
        }
        if (animateQuery && (row == null || row.getTag() == null)) return;
        Context context = getContext();
        if (row == null) row = makeRow(step);
        String lastQuery = row.getTag() instanceof String value ? value : "";
        boolean browsing = action.equals("open_page");
        List<ReplySources.Source> sites = action.equals("search") ? step.sources() : browsing
                ? timeline.browsedSources(step) : java.util.Collections.emptyList();
        String label;
        if (action.equals("search")) {
            List<String> queries = queries(step);
            if (pending && !queries.isEmpty()) {
                int index = queries.indexOf(lastQuery);
                label = AppLanguage.text("搜索  ") + queries.get((index < 0 ? 0 : animateQuery ? index + 1 : index) % queries.size());
                if (animateQuery && queries.size() <= 1) return;
            } else if (pending) label = AppLanguage.text("搜索中…");
            else if (step.allFailed() || step.isPending()) label = AppLanguage.text("搜索未完成");
            else if (sites.isEmpty()) label = AppLanguage.text("未搜索到相关内容");
            else label = AppLanguage.format(step.isDeep() ? "搜索到 %1$d 个网页" : "已阅读 %1$d 个网页", sites.size());
        } else if (action.equals("read_link")) label = AppLanguage.text("正在阅读");
        else if (action.equals("find_in_page")) label = step.allFailed() ? AppLanguage.text("查找失败") : AppLanguage.text("查找关键词");
        else label = step.allFailed() ? AppLanguage.text("浏览页面失败") : AppLanguage.text("浏览 ") + step.calls.size() + AppLanguage.text(" 个页面");

        row.setVisibility(VISIBLE);
        row.removeAllViews();
        row.setTag(pending && label.startsWith(AppLanguage.text("搜索  ")) ? label.substring(4) : null);
        boolean canOpen = !sites.isEmpty() && (browsing || !pending);
        row.setOnClickListener(canOpen ? v -> openSources.accept(sites) : null);
        row.setClickable(canOpen);
        int iconId = action.equals("search") ? R.drawable.ds_search
                : action.equals("read_link") ? R.drawable.ds_source_link : R.drawable.ds_globe;
        ImageView marker = icon(iconId, skin.hint);
        marker.setBackgroundColor(skin.page);
        marker.setPadding(dp(context, 1), dp(context, 3), dp(context, 1), dp(context, 3));
        row.addView(marker, linear(context, 18, 23));
        LinearLayout details = new LinearLayout(context);
        details.setOrientation(VERTICAL);
        LinearLayout.LayoutParams detailsLayout = new LinearLayout.LayoutParams(0, WRAP, 1);
        detailsLayout.leftMargin = dp(context, 6);
        row.addView(details, detailsLayout);
        LinearLayout headline = new LinearLayout(context);
        headline.setGravity(Gravity.CENTER_VERTICAL);
        TextView caption = text(context, label, 13, skin.hint, false);
        caption.setSingleLine();
        caption.setEllipsize(TextUtils.TruncateAt.END);
        headline.addView(caption, canOpen ? linear(context, WRAP, WRAP) : new LinearLayout.LayoutParams(0, WRAP, 1));
        if (canOpen) {
            int width = 20 + 13 * (Math.min(4, sites.size()) - 1);
            LinearLayout.LayoutParams logos = linear(context, width, 21);
            logos.leftMargin = dp(context, 7);
            headline.addView(SourceLogos.stack(context, sites), logos);
        }
        if (animateQuery) {
            caption.setAlpha(0);
            caption.animate().alpha(1).setDuration(300).start();
        }
        details.addView(headline, linear(context, MATCH, 23));
        if (!action.equals("search") && !browsing && !step.allFailed()) addToolDetails(step, details);
    }

    private void addToolDetails(ReplyTimeline.Step step, LinearLayout details) {
        Context context = getContext();
        int count = 0;
        for (JSONObject call : step.calls.values()) {
            if (count >= 5) break;
            JSONObject action = call.optJSONObject("action");
            JSONObject page = call.optJSONObject("page");
            String url = field(page, "url");
            if (url.isEmpty()) url = field(action, "url");
            String title = step.action.equals("find_in_page") ? field(action, "pattern") : field(page, "title");
            if (title.isEmpty() && !step.action.equals("find_in_page")) title = url;
            if (title.isEmpty()) continue;
            count++;
            boolean failed = field(call, "status").equals("failed");
            boolean link = !failed && !step.action.equals("find_in_page") && ReplySources.isWebUrl(url);
            String value = link ? title + "  ↗" : title;
            TextView item = text(context, value, 12, link ? skin.accentText : skin.hint, false);
            item.setSingleLine();
            item.setEllipsize(TextUtils.TruncateAt.END);
            item.setPadding(dp(context, 7), 0, dp(context, 7), 0);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setBackground(round(context, skin.subtle, 6, 0));
            if (link) {
                String target = url;
                item.setOnClickListener(v -> openUrl.accept(target));
            }
            LinearLayout.LayoutParams params = linear(context, WRAP, 25);
            params.topMargin = dp(context, 3);
            details.addView(item, params);
        }
    }

    private static List<String> queries(ReplyTimeline.Step step) {
        List<String> results = new ArrayList<>();
        for (JSONObject call : step.calls.values()) {
            JSONObject action = call.optJSONObject("action");
            JSONArray terms = action == null ? null : action.optJSONArray("queries");
            if (terms == null) continue;
            for (int i = 0; i < terms.length(); i++) {
                String term = terms.optString(i);
                if (!term.trim().isEmpty() && !results.contains(term)) results.add(term);
            }
        }
        return results;
    }

    private LinearLayout makeRow(ReplyTimeline.Step step) {
        Context context = getContext();
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(context, 5), 0, dp(context, 5));
        body.addView(row, linear(context, MATCH, WRAP));
        rows.put(step, row);
        return row;
    }

    private ImageView icon(int drawable, int color) {
        ImageView image = new ImageView(getContext());
        image.setImageResource(drawable);
        image.setColorFilter(color);
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private Runnable manualToggle = () -> {};

    void onManualToggle(Runnable action) { manualToggle = action; }

    private void setExpanded(boolean open, boolean animate) {
        if (expanded == open) return;
        expanded = open;
        scheduleQueryCycle();
        if (open && deferredSteps) {
            deferredSteps = false;
            renderSteps();
        }
        int height = body.getLayoutParams().height;
        int start = body.getVisibility() != VISIBLE ? 0 : height >= 0 ? height : body.getHeight();
        cancelExpansion();
        header.setContentDescription(title.getText() + (open ? AppLanguage.text("，收起") : AppLanguage.text("，展开")));
        float rotation = open ? 90 : 0;
        arrow.animate().cancel();
        if (!animate || getWidth() <= 0) {
            arrow.setRotation(rotation);
            setBody(open);
            return;
        }

        var easing = new AccelerateDecelerateInterpolator();
        arrow.animate().rotation(rotation).setDuration(EXPANSION_DURATION).setInterpolator(easing).start();
        body.setVisibility(VISIBLE);
        body.getLayoutParams().height = WRAP;
        body.measure(MeasureSpec.makeMeasureSpec(getWidth(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int end = open ? body.getMeasuredHeight() : 0;
        body.getLayoutParams().height = start;
        body.requestLayout();
        expansion = ValueAnimator.ofInt(start, end);
        expansion.setDuration(EXPANSION_DURATION);
        expansion.setInterpolator(easing);
        expansion.addUpdateListener(animation -> {
            body.getLayoutParams().height = (int) animation.getAnimatedValue();
            body.requestLayout();
        });
        expansion.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (expansion == animation) {
                    expansion = null;
                    setBody(open);
                }
            }
        });
        expansion.start();
    }

    private void setBody(boolean open) {
        body.getLayoutParams().height = WRAP;
        body.setVisibility(open ? VISIBLE : GONE);
        body.requestLayout();
    }

    private void cancelExpansion() {
        ValueAnimator previous = expansion;
        expansion = null;
        if (previous != null) previous.cancel();
    }

    private void scheduleQueryCycle() {
        removeCallbacks(cycleQueries);
        if (live && expanded && isAttachedToWindow()) postDelayed(cycleQueries, 2000);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        scheduleQueryCycle();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(cycleQueries);
        super.onDetachedFromWindow();
    }
}

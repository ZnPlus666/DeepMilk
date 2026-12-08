package studio.deepsink.study;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static studio.deepsink.study.Ui.*;

final class HistoryListAdapter extends BaseAdapter {
    static final int DATE_HEIGHT_DP = 32;
    private static final int ROW_HEIGHT_DP = 43;
    private static final int DATE = 0, CONVERSATION = 1, SELECT = 2, SEARCH = 3, EMPTY = 4, PINNED_DIVIDER = 5;

    interface Actions {
        void open(ChatStore.Session session, HistorySearch.Target target);
        void showMenu(ChatStore.Session session, View anchor);
        void select(ChatStore.Session session, boolean selected);
    }

    interface Row { default String group() { return ""; } }
    record DateRow(String group) implements Row {}
    record PinnedDivider(String group) implements Row {}
    record Conversation(ChatStore.Session session, String title, String group) implements Row {}
    record SearchResult(ChatStore.Session session, HistorySearch.Target target, String title, String date,
                        HistorySearch.Fragment titleMatch, HistorySearch.Fragment excerpt) implements Row {}
    record Empty(String label) implements Row {}
    private record ConversationView(TextView title, ImageButton more) {}
    private record SearchView(TextView title, TextView date, TextView preview) {}

    private final Context context;
    private final Colors skin;
    private final int muted, tint;
    private final Set<ChatStore.Session> selected;
    private final Actions actions;
    private List<Row> rows = Collections.emptyList();
    private String active = "";
    private boolean selecting;

    HistoryListAdapter(Context context, int muted, int tint, Set<ChatStore.Session> selected, Actions actions) {
        this.context = context;
        this.skin = colors(context);
        this.muted = muted;
        this.tint = tint;
        this.selected = selected;
        this.actions = actions;
    }

    boolean submit(List<Row> rows, String active, boolean selecting) {
        if (!selecting && !this.selecting && rows == this.rows && active.equals(this.active)) return false;
        this.rows = rows;
        this.active = active;
        this.selecting = selecting;
        notifyDataSetChanged();
        return true;
    }

    static List<Row> historyRows(List<ChatStore.Session> sessions, ChatStore.HistoryDates dates) {
        List<ChatStore.Session> ordered = new ArrayList<>(sessions);
        ordered.sort(Comparator.comparing((ChatStore.Session session) -> !session.pinned)
                .thenComparing(Comparator.comparingLong((ChatStore.Session session) -> session.updatedAt).reversed()));
        List<Row> rows = new ArrayList<>();
        String group = "";
        boolean previousPinned = false;
        for (ChatStore.Session session : ordered) {
            if (previousPinned && !session.pinned) rows.add(new PinnedDivider(group));
            String next = session.group(dates);
            if (!group.equals(next)) {
                rows.add(new DateRow(next));
                group = next;
            }
            rows.add(new Conversation(session, session.title(), group));
            previousPinned = session.pinned;
        }
        if (rows.isEmpty()) rows.add(new Empty(AppLanguage.text("暂无对话")));
        return rows;
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Row getItem(int position) { return rows.get(position); }
    @Override public long getItemId(int position) { return position; }
    @Override public int getViewTypeCount() { return 6; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int position) { return !(getItem(position) instanceof PinnedDivider); }
    @Override public int getItemViewType(int position) {
        Row row = getItem(position);
        if (row instanceof DateRow) return DATE;
        if (row instanceof PinnedDivider) return PINNED_DIVIDER;
        if (row instanceof Conversation) return selecting ? SELECT : CONVERSATION;
        return row instanceof SearchResult ? SEARCH : EMPTY;
    }

    boolean isActive(Row row) {
        return !selecting && row instanceof Conversation chat && chat.session().id.equals(active);
    }

    @Override public View getView(int position, View recycled, ViewGroup parent) {
        if (recycled != null) {
            recycled.animate().cancel();
            recycled.setTranslationX(0);
        }
        Row row = getItem(position);
        return switch (getItemViewType(position)) {
            case DATE -> date((DateRow) row, (TextView) recycled);
            case CONVERSATION -> conversation((Conversation) row, (LinearLayout) recycled);
            case SELECT -> checkbox((Conversation) row, (CheckBox) recycled);
            case SEARCH -> search((SearchResult) row, (LinearLayout) recycled);
            case PINNED_DIVIDER -> pinnedDivider(recycled);
            default -> empty((Empty) row, (TextView) recycled);
        };
    }

    private View pinnedDivider(View recycled) {
        if (recycled != null) return recycled;
        FrameLayout row = new FrameLayout(context);
        row.setLayoutParams(listParams(ROW_HEIGHT_DP));
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        View line = new View(context);
        line.setBackgroundColor(historyDivider(skin));
        FrameLayout.LayoutParams position = frame(context, MATCH, 1, Gravity.CENTER_VERTICAL);
        position.leftMargin = position.rightMargin = dp(context, 18);
        row.addView(line, position);
        return row;
    }

    private TextView date(DateRow row, TextView view) {
        if (view == null) {
            view = text(context, "", 13, muted, false);
            view.setPadding(dp(context, 11), 0, 0, 0);
            view.setBackgroundColor(historySurface(skin));
            view.setLayoutParams(listParams(DATE_HEIGHT_DP));
        }
        view.setText(row.group());
        return view;
    }

    private View conversation(Conversation row, LinearLayout view) {
        if (view == null) {
            view = new LinearLayout(context);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setLayoutParams(listParams(ROW_HEIGHT_DP));
            TextView title = text(context, "", 15, skin.ink, false);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(dp(context, 11), 0, dp(context, 10), 0);
            view.addView(title, new LinearLayout.LayoutParams(0, MATCH, 1));
            ImageButton more = glyphButton(context, R.drawable.history_more, AppLanguage.text("对话操作"), () -> {});
            more.setImageTintList(ColorStateList.valueOf(muted));
            view.addView(more, linear(context, 42, MATCH));
            view.setTag(new ConversationView(title, more));
        }
        var controls = (ConversationView) view.getTag();
        LinearLayout anchor = view;
        boolean current = isActive(row);
        controls.title().setText(row.title());
        controls.title().setTextColor(current ? skin.accentText : skin.ink);
        controls.more().setVisibility(current ? View.VISIBLE : View.GONE);
        controls.more().setOnClickListener(button -> actions.showMenu(row.session(), anchor));
        view.setBackground(ripple(context, current ? tint : 0, 14));
        bindActions(view, row.session(), null);
        return view;
    }

    private View checkbox(Conversation row, CheckBox view) {
        if (view == null) {
            view = new CheckBox(context);
            StateListDrawable indicator = new StateListDrawable();
            indicator.addState(new int[]{android.R.attr.state_checked}, context.getDrawable(R.drawable.history_select_checked));
            var empty = context.getDrawable(R.drawable.history_select_empty).mutate();
            empty.setTint(skin.dark ? 0xff818181 : 0xffc4cdcb);
            indicator.addState(new int[0], empty);
            view.setButtonDrawable(new InsetDrawable(indicator, 0, 0, dp(context, 10), 0));
            view.setTextSize(15);
            view.setTextColor(skin.ink);
            view.setPadding(dp(context, 10), 0, dp(context, 12), 0);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setBackground(null);
            view.setSingleLine(true);
            view.setEllipsize(TextUtils.TruncateAt.END);
            view.setLayoutParams(listParams(ROW_HEIGHT_DP));
        }
        view.setText(row.title());
        view.setChecked(selected.contains(row.session()));
        view.setOnClickListener(button -> actions.select(row.session(), ((CheckBox) button).isChecked()));
        return view;
    }

    private View search(SearchResult row, LinearLayout view) {
        if (view == null) {
            view = new LinearLayout(context);
            view.setOrientation(LinearLayout.VERTICAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(dp(context, 11), 0, dp(context, 10), 0);
            view.setBackground(ripple(context, 0, 12));
            float fontScale = Math.max(1, context.getResources().getConfiguration().fontScale);
            view.setLayoutParams(new AbsListView.LayoutParams(MATCH, dp(context, 18 + 40 * fontScale)));
            LinearLayout header = new LinearLayout(context);
            header.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(context, "", 15, skin.ink, false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            header.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1));
            TextView date = text(context, "", 12, muted, false);
            date.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            date.setSingleLine(true);
            var dateLayout = linear(context, WRAP, WRAP);
            dateLayout.setMarginStart(dp(context, 8));
            header.addView(date, dateLayout);
            view.addView(header, linear(context, MATCH, WRAP));
            TextView preview = text(context, "", 13, muted, false);
            preview.setSingleLine(true);
            preview.setEllipsize(TextUtils.TruncateAt.END);
            var previewLayout = linear(context, MATCH, WRAP);
            previewLayout.topMargin = dp(context, 4);
            view.addView(preview, previewLayout);
            view.setTag(new SearchView(name, date, preview));
        }
        var text = (SearchView) view.getTag();
        text.title().setText(row.titleMatch() == null ? row.title() : styled(row.titleMatch(), true));
        text.date().setText(row.date());
        text.preview().setVisibility(row.excerpt() == null ? View.GONE : View.VISIBLE);
        text.preview().setText(row.excerpt() == null ? "" : styled(row.excerpt(), false));
        bindActions(view, row.session(), row.target());
        return view;
    }

    private void bindActions(View view, ChatStore.Session session, HistorySearch.Target target) {
        view.setOnClickListener(v -> actions.open(session, target));
        view.setOnLongClickListener(v -> {
            actions.showMenu(session, v);
            return true;
        });
    }

    private CharSequence styled(HistorySearch.Fragment fragment, boolean title) {
        SpannableString value = new SpannableString(fragment.text());
        for (HistorySearch.Range match : fragment.matches()) {
            Object style = title ? new StyleSpan(Typeface.BOLD) : new ForegroundColorSpan(skin.ink);
            value.setSpan(style, match.start(), match.end(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return value;
    }

    private View empty(Empty row, TextView view) {
        if (view == null) {
            view = text(context, "", 14, skin.hint, false);
            view.setGravity(Gravity.CENTER);
            view.setLayoutParams(listParams(67));
        }
        view.setText(row.label());
        return view;
    }

    private AbsListView.LayoutParams listParams(int height) {
        return new AbsListView.LayoutParams(MATCH, dp(context, height));
    }
}

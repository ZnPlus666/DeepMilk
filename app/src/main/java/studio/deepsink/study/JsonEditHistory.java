package studio.deepsink.study;

import java.util.ArrayDeque;

/** Bounded edit deltas, independent for each request/response document. */
final class JsonEditHistory {
    record Edit(int start, String before, String after, int selectionStart, int selectionEnd) {
        int cost() { return before.length() + after.length(); }
    }

    private final ArrayDeque<Edit> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private int cost;

    void record(Edit edit) {
        if (edit.before().equals(edit.after())) return;
        redo.clear();
        undo.addLast(edit);
        cost += edit.cost();
        while (undo.size() > 200 || (cost > 1_000_000 && undo.size() > 1)) cost -= undo.removeFirst().cost();
    }

    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }

    Edit undo() {
        if (undo.isEmpty()) return null;
        Edit edit = undo.removeLast();
        redo.addLast(edit);
        cost -= edit.cost();
        return edit;
    }

    Edit redo() {
        if (redo.isEmpty()) return null;
        Edit edit = redo.removeLast();
        undo.addLast(edit);
        cost += edit.cost();
        return edit;
    }

    void clear() { undo.clear(); redo.clear(); cost = 0; }
}

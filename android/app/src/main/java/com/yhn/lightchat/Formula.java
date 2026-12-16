package com.yhn.lightchat;

import java.util.*;

/**
 * A bounded parser for common math. Keep the source if interpreting it could change its meaning.
 */
final class Formula {
    static final Map<String, String> SYMBOL = new HashMap<>();

    static {
        String[] names =
                "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon phi chi psi omega"
                        .split(" ");
        String lower = "αβγδεζηθικλμνξοπρστυφχψω", upper = lower.toUpperCase(Locale.ROOT);
        for (int i = 0; i < names.length; i++) {
            String n = names[i];
            SYMBOL.put(n, lower.substring(i, i + 1));
            SYMBOL.put(
                    Character.toUpperCase(n.charAt(0)) + n.substring(1), upper.substring(i, i + 1));
        }
        for (String word :
                ("infty:∞ sum:∑ prod:∏ int:∫ iint:∬ oint:∮ cdot:· times:× div:÷ pm:± mp:∓ partial:∂"
                     + " nabla:∇ le:≤ leq:≤ ge:≥ geq:≥ neq:≠ ne:≠ approx:≈ equiv:≡ sim:∼ propto:∝"
                     + " to:→ rightarrow:→ Rightarrow:⇒ leftarrow:← Leftrightarrow:⇔ in:∈ notin:∉"
                     + " forall:∀ exists:∃ cap:∩ cup:∪ lvert:| rvert:| vert:| lVert:‖ rVert:‖"
                     + " Vert:‖ langle:⟨ rangle:⟩ ldots:… cdots:⋯ dots:… varepsilon:ε varphi:φ"
                     + " mathbbR:ℝ otimes:⊗ oplus:⊕ circ:∘ perp:⊥ angle:∠ prime:′")
                        .split(" ")) {
            String[] p = word.split(":");
            SYMBOL.put(p[0], p[1]);
        }
        for (String n :
                "sin cos tan cot arcsin arccos arctan exp ln log lg lim max min sup inf arg det dim mod gcd sinh cosh tanh"
                        .split(" ")) SYMBOL.put(n, n);
    }

    static final class Script {
        final int from, to;
        final boolean up;

        Script(int a, int b, boolean up) {
            from = a;
            to = b;
            this.up = up;
        }
    }

    final List<Script> scripts = new ArrayList<>();
    final StringBuilder text = new StringBuilder();
    final String src;
    int pos;

    Formula(String raw) {
        src = raw;
        try {
            if (src.length() > 12000) throw new IllegalArgumentException();
            while (pos < src.length()) atom(0);
        } catch (IllegalArgumentException ex) {
            text.setLength(0);
            text.append(src);
            scripts.clear();
        }
    }

    void arg(int d) {
        while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        atom(d + 1);
    }

    void atom(int d) {
        if (pos >= src.length() || d > 32) throw new IllegalArgumentException();
        char c = src.charAt(pos++);
        if (c == '{') {
            while (pos < src.length() && src.charAt(pos) != '}') atom(d + 1);
            if (pos >= src.length()) throw new IllegalArgumentException();
            pos++;
            return;
        }
        if (c == '}') throw new IllegalArgumentException();
        if (c == '^' || c == '_') {
            int start = text.length();
            arg(d);
            if (start < text.length()) scripts.add(new Script(start, text.length(), c == '^'));
            return;
        }
        if (c == '&' && src.contains("\\begin{aligned}")) return;
        if (c != '\\') {
            text.append(c);
            return;
        }
        if (pos == src.length()) throw new IllegalArgumentException();
        int a = pos;
        while (pos < src.length() && isLetter(src.charAt(pos))) pos++;
        if (a == pos) {
            char next = src.charAt(pos++);
            if (next == '\\') text.append('\n');
            else if (",;: ".indexOf(next) >= 0) text.append(' ');
            else if (next != '!') text.append(next == '|' ? '‖' : next);
            return;
        }
        String op = src.substring(a, pos);
        if (SYMBOL.containsKey(op)) {
            text.append(SYMBOL.get(op));
            return;
        }
        switch (op) {
            case "left":
            case "right":
            case "limits":
            case "displaystyle":
                return;
            case "quad":
            case "qquad":
                text.append("  ");
                return;
            case "frac":
            case "tfrac":
            case "dfrac":
                text.append('(');
                arg(d);
                text.append(") / (");
                arg(d);
                text.append(')');
                return;
            case "sqrt":
                if (src.startsWith("[", pos)) throw new IllegalArgumentException();
                text.append("√(");
                arg(d);
                text.append(')');
                return;
            case "hat":
            case "bar":
            case "vec":
                arg(d);
                text.append(op.equals("hat") ? '̂' : op.equals("vec") ? '⃗' : '̄');
                return;
            case "mathrm":
            case "mathbf":
            case "mathsf":
            case "mathit":
            case "operatorname":
            case "text":
            case "boxed":
            case "mathbb":
            case "mathcal":
            case "boldsymbol":
            case "textbf":
                int start = text.length();
                arg(d);
                if (text.length() == start + 1) {
                    String key = op + text.charAt(start);
                    if (key.equals("mathbbE")) text.replace(start, start + 1, "𝔼");
                    if (key.equals("mathbbR")) text.setCharAt(start, 'ℝ');
                    if (key.equals("mathcalL")) text.setCharAt(start, 'ℒ');
                }
                return;
            case "begin":
            case "end":
                if (!src.startsWith("{aligned}", pos)) throw new IllegalArgumentException();
                pos += 9;
                return;
            default:
                throw new IllegalArgumentException();
        }
    }

    static boolean isLetter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }
}

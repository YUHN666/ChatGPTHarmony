package com.yhn.lightchat;

import android.animation.*;
import android.content.Context;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.widget.*;

/** Short transitions for changes of state, never for individual tokens. */
final class Motion {
    private static final PathInterpolator EASE = new PathInterpolator(.18f, .8f, .2f, 1f);
    static final int QUICK = 185, PAGE = 290;

    private Motion() {}

    private static Appearance.Animations mode(View v) {
        Context context = v.getContext();
        while (context instanceof android.content.ContextWrapper && !(context instanceof Ui))
            context = ((android.content.ContextWrapper) context).getBaseContext();
        return context instanceof Ui ? ((Ui) context).animations : Appearance.Animations.SYSTEM;
    }

    static boolean enabled(View v) {
        return mode(v).enabled(ValueAnimator.areAnimatorsEnabled());
    }

    interface Step {
        void update(float progress);
    }

    // Each view owns a single cancellable transition. The opt-in compatibility
    // path uses the display clock, with no writes to the system animation settings.
    private static final class Track implements Runnable, View.OnAttachStateChangeListener {
        final View view;
        final int ms;
        final Step step;
        long start = -1;
        ValueAnimator animator;

        Track(View view, int ms, Step step) {
            this.view = view;
            this.ms = ms;
            this.step = step;
        }

        void begin() {
            view.setTag(R.id.motion_frame, this);
            view.addOnAttachStateChangeListener(this);
            step.update(0);
            if (view.getTag(R.id.motion_frame) == this) view.postOnAnimation(this);
        }

        @Override
        public void run() {
            if (view.getTag(R.id.motion_frame) != this) return;
            // Start the clock after the new conversation has been built and attached.
            if (mode(view) != Appearance.Animations.COMPAT) {
                animator = ValueAnimator.ofFloat(0, 1);
                animator.setDuration(ms);
                animator.setInterpolator(EASE);
                animator.addUpdateListener(a -> tick((float) a.getAnimatedValue()));
                animator.start();
                return;
            }
            long now = android.os.SystemClock.uptimeMillis();
            if (start < 0) start = now;
            float t = Math.min(1f, (now - start) / (float) ms);
            tick(t >= 1 ? 1f : EASE.getInterpolation(t));
            if (view.getTag(R.id.motion_frame) == this) view.postOnAnimation(this);
        }

        void tick(float t) {
            if (view.getTag(R.id.motion_frame) != this) return;
            if (t >= 1) clear();
            step.update(t);
        }

        void clear() {
            view.removeOnAttachStateChangeListener(this);
            view.removeCallbacks(this);
            view.setTag(R.id.motion_frame, null);
        }

        @Override
        public void onViewAttachedToWindow(View v) {}

        @Override
        public void onViewDetachedFromWindow(View v) {
            cancel(v);
        }
    }

    static boolean running(View v) {
        return v.getTag(R.id.motion_frame) != null;
    }

    static void cancel(View v) {
        Track old = (Track) v.getTag(R.id.motion_frame);
        if (old != null) {
            old.clear();
            if (old.animator != null) old.animator.cancel();
        }
    }

    static void play(View v, int duration, Step step) {
        cancel(v);
        if (!enabled(v)) {
            step.update(1f);
            return;
        }
        new Track(v, duration, step).begin();
    }

    private static float dp(View v, int n) {
        return n * v.getResources().getDisplayMetrics().density;
    }

    static void enter(View v, int offset) {
        reveal(v, offset, .18f, PAGE);
    }

    static void changed(View v) {
        reveal(v, 6, .48f, QUICK);
    }

    static void turn(View v, boolean stopping) {
        if (!enabled(v)) return;
        int center = android.view.animation.Animation.RELATIVE_TO_SELF;
        android.view.animation.RotateAnimation a =
                new android.view.animation.RotateAnimation(
                        stopping ? -32 : 32, 0f, center, .5f, center, .5f);
        a.setDuration(QUICK);
        a.setInterpolator(EASE);
        v.startAnimation(a);
    }

    static void theme(ViewGroup root, int from, int to) {
        if (from == to || !enabled(root)) return;
        ArgbEvaluator colors = new ArgbEvaluator();
        play(root, PAGE, t -> root.setBackgroundColor((int) colors.evaluate(t, from, to)));
    }

    private static void reveal(View v, int offset, float start, int duration) {
        float delta = dp(v, offset);
        play(
                v,
                duration,
                t -> {
                    v.setAlpha(start + (1 - start) * t);
                    v.setTranslationY(delta * (1 - t));
                });
    }

    // StateListAnimator handles releases, cancelled gestures, keyboard and accessibility clicks.
    static void pressable(View v, float scale) {
        if (!enabled(v)) return;
        StateListAnimator states = new StateListAnimator();
        states.addState(
                new int[] {android.R.attr.state_enabled, android.R.attr.state_pressed},
                scaleTo(v, scale, 85));
        states.addState(new int[0], scaleTo(v, 1, QUICK));
        v.setStateListAnimator(states);
    }

    private static Animator scaleTo(View v, float value, int duration) {
        ObjectAnimator a =
                ObjectAnimator.ofPropertyValuesHolder(
                        v,
                        PropertyValuesHolder.ofFloat(View.SCALE_X, value),
                        PropertyValuesHolder.ofFloat(View.SCALE_Y, value));
        a.setDuration(duration);
        a.setInterpolator(EASE);
        return a;
    }

    static void available(View button, boolean active) {
        float target = active ? 1f : .45f;
        boolean changed = button.isEnabled() != active;
        button.setEnabled(active);
        if (!button.isLaidOut() || !enabled(button)) {
            cancel(button);
            button.setAlpha(target);
        } else if (changed) {
            float start = button.getAlpha();
            play(button, QUICK, t -> button.setAlpha(start + (target - start) * t));
        }
    }

    // Track the requested visibility, not the current visibility during an exit.
    static void floating(View button, boolean show) {
        if (button.isActivated() == show) return;
        button.setActivated(show);
        cancel(button);
        button.setClickable(show);
        if (!enabled(button)) {
            button.setVisibility(show ? View.VISIBLE : View.GONE);
            button.setTranslationY(0);
            button.setAlpha(1);
            return;
        }
        if (button.getVisibility() != View.VISIBLE) {
            button.setTranslationY(dp(button, 10));
            button.setAlpha(0f);
            button.setVisibility(View.VISIBLE);
        }
        float start = button.getAlpha(), end = show ? 1 : 0;
        play(
                button,
                QUICK,
                t -> {
                    float alpha = start + (end - start) * t;
                    button.setTranslationY(dp(button, 10) * (1 - alpha));
                    button.setAlpha(alpha);
                    if (!show && t >= 1) button.setVisibility(View.GONE);
                });
    }

    /** Measure the live contents normally, revealing only a fraction of their current height. */
    static final class Fold extends LinearLayout {
        private float fraction;
        private boolean open;

        Fold(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setVisibility(GONE);
        }

        boolean isOpen() {
            return open;
        }

        void setOpen(boolean value) {
            if (value == open) return;
            open = value;
            cancel(this);
            if (!enabled(this) || !isAttachedToWindow()) {
                apply(open ? 1f : 0f);
                return;
            }
            setVisibility(VISIBLE);
            float start = fraction, end = open ? 1 : 0;
            play(this, open ? PAGE : QUICK, t -> apply(start + (end - start) * t));
        }

        private void apply(float value) {
            fraction = value;
            setAlpha(value);
            setVisibility(value == 0 && !open ? GONE : VISIBLE);
            requestLayout();
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, h);
            setMeasuredDimension(getMeasuredWidth(), Math.round(getMeasuredHeight() * fraction));
        }

        @Override
        protected void onDetachedFromWindow() {
            cancel(this);
            apply(open ? 1f : 0f);
            super.onDetachedFromWindow();
        }
    }

    /** A single scroll animation follows the moving bottom edge. A finger always takes priority. */
    static final class Reader extends ScrollView {
        private final java.util.function.BooleanSupplier follow;
        private boolean touching;

        Reader(Context context, java.util.function.BooleanSupplier follow) {
            super(context);
            this.follow = follow;
        }

        private int bottom() {
            return Math.max(0, getChildAt(0).getHeight() - getHeight());
        }

        void latest(boolean smooth, boolean manual) {
            if (touching || running(this) || getHeight() == 0) return;
            int start = getScrollY(), distance = bottom() - start;
            if (distance <= 0) return;
            if (!smooth || !enabled(this) || (!manual && distance > getHeight())) {
                scrollTo(0, bottom());
                return;
            }
            play(
                    this,
                    manual ? 265 : 105,
                    t -> scrollTo(0, Math.round(start + (bottom() - start) * t)));
        }

        void interrupt() {
            cancel(this);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                touching = true;
                interrupt();
            }
            boolean handled = super.dispatchTouchEvent(event);
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL
                    || !handled) {
                touching = false;
                if (follow.getAsBoolean()) latest(true, false);
            }
            return handled;
        }

        @Override
        protected void onDetachedFromWindow() {
            interrupt();
            super.onDetachedFromWindow();
        }
    }
}

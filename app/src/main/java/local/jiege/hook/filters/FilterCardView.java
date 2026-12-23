package local.jiege.hook.filters;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import java.util.WeakHashMap;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import local.jiege.hook.common.Symbols;

/** The native two-row filter card, shared by catalog filters, Pro presets and master looks. */
final class FilterCardView {
    private static final int[] WHITE_LABEL = {0xFFFFFFFF, 0xFFB9B9B9};
    final TextView title;
    private final TextView label;
    private final View box;

    /**
     * The card's two text views: the title is the one inflated as effect_style_filter_hint, the
     * label the other one (created in code).
     */
    FilterCardView(Object manager) throws Throwable {
        TextView title = null, label = null;
        for (java.lang.reflect.Field field : Symbols.get().<java.lang.reflect.Field>all("Card.texts")) {
            TextView view = (TextView) field.get(manager);
            if (view == null) continue;
            boolean isTitle = false;
            try {
                isTitle = view.getId() > 0 && "effect_style_filter_hint".equals(view.getResources().getResourceEntryName(view.getId()));
            } catch (Resources.NotFoundException notNamed) {
                // a view without a resource name is the label
            }
            if (isTitle) title = view;
            else label = view;
        }
        this.title = title;
        this.label = label;
        box = (View) Symbols.get().get("Card.labelBox", manager);
    }

    private static WeakReference<TextView> marquee = new WeakReference<>(null);

    static void endMarquee(Object manager) throws Throwable {
        TextView text = marquee.get();
        if (text != null && text == new FilterCardView(manager).title) {
            text.setSelected(false);
            text.setEllipsize(null);
            marquee.clear();
        }
    }

    enum Style { NATIVE, CATALOG, MASTER_LOOK }

    private static final WeakHashMap<TextView, ColorStateList> originalText = new WeakHashMap<>();

    private static int brandColor(FilterEntry.Category category) {
        if (category == null) return 0;
        return switch (category) {
            case SIGMA_FP -> 0xFF191919;
            case OM_1_II -> 0xFF004B87;
            case SONY_A7_IV -> 0xFFF05A00;
            case NIKON_Z8 -> 0xFFFFE100;
            case ARRI_C3, ARRI_C4 -> 0xFF009BDE;
            case LEICA, L_LOG -> 0xFFE60012;
            default -> 0;
        };
    }

    void bind(String name, String subtitle, Style style, FilterEntry.Category category) {
        if (title == null) return;
        if (name != null) title.setText(name);
        if (label == null) return;
        if (subtitle != null) {
            label.setText(subtitle);
            label.setVisibility(View.VISIBLE);
            if (box != null) box.setVisibility(View.VISIBLE);
            int color = brandColor(category);
            if (color != 0) {
                originalText.putIfAbsent(label, label.getTextColors());
                label.setTextColor(Color.luminance(color) > 0.179f ? Color.BLACK : Color.WHITE);
            } else {
                ColorStateList original = originalText.remove(label);
                if (original != null) label.setTextColor(original);
            }
            if (style != Style.NATIVE) {
                paintLabel(label, color);
                if (box != null) paintLabel(box, color);
            }
        }

        int width;
        if (style == Style.MASTER_LOOK) {
            Resources res = title.getResources();
            width = res.getDimensionPixelSize(res.getIdentifier(
                    "effect_style_filter_hint_label_default_width", "dimen", "com.oplus.camera"));
            boolean scroll = textWidth(title) > width;
            title.setEllipsize(scroll ? TextUtils.TruncateAt.MARQUEE : null);
            title.setSelected(scroll);
            if (scroll) marquee = new WeakReference<>(title);
        } else {
            width = Math.max(textWidth(title), textWidth(label));
            width = Math.max(width, Math.max(title.getLayoutParams().width, label.getLayoutParams().width));
        }
        setWidth(title, width);
        setWidth(label, width);
        if (box != null) setWidth(box, width);
    }

    private static int textWidth(TextView text) {
        return (int) Math.ceil(text.getPaint().measureText(text.getText().toString()))
                + text.getCompoundPaddingLeft() + text.getCompoundPaddingRight();
    }

    private static void setWidth(View view, int width) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params.width == width) return;
        params.width = width;
        view.setLayoutParams(params);
    }

    private static void paintLabel(View view, int color) {
        GradientDrawable background = new GradientDrawable();
        if (color == 0) {
            background.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            background.setColors(WHITE_LABEL);
        } else {
            background.setColor(color);
        }
        if (view.getBackground() instanceof GradientDrawable) {
            float[] radii = ((GradientDrawable) view.getBackground()).getCornerRadii();
            if (radii != null) background.setCornerRadii(radii);
            else background.setCornerRadius(((GradientDrawable) view.getBackground()).getCornerRadius());
        }
        view.setBackground(background);
    }
}

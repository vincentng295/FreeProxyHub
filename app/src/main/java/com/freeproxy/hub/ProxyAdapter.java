package com.freeproxy.hub;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Rows of the manual list. */
final class ProxyAdapter extends BaseAdapter {
    private final Context context;
    private List<Proxy> items = new ArrayList<>();
    private String selected = "";

    ProxyAdapter(Context context) {
        this.context = context;
    }

    void setItems(List<Proxy> list) {
        items = list;
        notifyDataSetChanged();
    }

    void setSelected(String uri) {
        selected = uri;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Proxy getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    private static final class Holder {
        TextView title, latency, detail;
        LinearLayout card;
    }

    @Override
    public View getView(int position, View convert, ViewGroup parent) {
        Holder h;
        if (convert == null) {
            h = new Holder();
            LinearLayout outer = Ui.column(context);
            outer.setPadding(0, Ui.dp(context, 3), 0, Ui.dp(context, 3));
            h.card = Ui.column(context);
            int p = Ui.dp(context, 12);
            h.card.setPadding(p, p, p, p);
            LinearLayout top = Ui.row(context);
            h.title = Ui.text(context, "", 15, Ui.TEXT, true);
            top.addView(h.title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            h.latency = Ui.text(context, "", 14, Ui.GREEN, true);
            top.addView(h.latency);
            h.card.addView(top);
            h.detail = Ui.text(context, "", 12, Ui.MUTED, false);
            h.card.addView(h.detail);
            outer.addView(h.card);
            outer.setTag(h);
            convert = outer;
        } else {
            h = (Holder) convert.getTag();
        }
        Proxy p = getItem(position);
        boolean on = p.uri().equals(selected);
        h.card.setBackground(Ui.box(context, on ? Ui.CARD_SELECTED : Ui.CARD, on ? Ui.ACCENT : Ui.LINE, 10));
        h.title.setText(Ui.flag(p.countryCode) + "  " + p.ip + ":" + p.port);
        h.latency.setText(p.timeout > 0 ? Math.round(p.timeout) + " ms" : "—");
        h.latency.setTextColor(p.timeout <= 0 ? Ui.MUTED : p.timeout < 800 ? Ui.GREEN : p.timeout < 2000 ? Ui.AMBER : Ui.RED);
        h.detail.setText(String.format(Locale.US, "%s · %s · %s · uptime %.0f%%%s\n%s%s",
                p.protocol.toUpperCase(Locale.ROOT), p.anonymity, p.ssl ? "HTTPS ✓" : "HTTPS ✗",
                100.0 * p.timesAlive / Math.max(1, p.timesAlive + p.timesDead),
                p.supported() ? "" : " · " + context.getString(R.string.unsupported),
                Ui.countryName(context, p.countryCode, p.country), p.city.isEmpty() ? "" : ", " + p.city));
        convert.setAlpha(p.supported() ? 1f : 0.5f);
        return convert;
    }
}

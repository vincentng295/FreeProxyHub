package com.freeproxy.hub;

import android.view.View;
import android.widget.AdapterView;
import android.widget.Spinner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** A spinner of countries ("all" first, then by number of proxies) that keeps its choice across reloads. */
final class CountryPicker {
    final Spinner view;
    private final String allLabel;
    private final List<String> codes = new ArrayList<>();
    private String selected = "";

    CountryPicker(Spinner view, String allLabel, String initial, Consumer<String> onChange) {
        this.view = view;
        this.allLabel = allLabel;
        this.selected = initial;
        view.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                if (position < 0 || position >= codes.size()) return;
                String code = codes.get(position);
                if (code.equals(selected)) return;
                selected = code;
                onChange.accept(code);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    String selected() {
        return selected;
    }

    /** @param proxies the proxies to count; countries without any are not listed (except the current choice) */
    void update(List<Proxy> proxies) {
        Map<String, Integer> count = new TreeMap<>();
        Map<String, String> names = new TreeMap<>();
        for (Proxy p : proxies) {
            if (p.countryCode.isEmpty()) continue;
            count.merge(p.countryCode, 1, Integer::sum);
            names.put(p.countryCode, p.country);
        }
        if (!selected.isEmpty() && !count.containsKey(selected)) {
            count.put(selected, 0);
            names.put(selected, selected);
        }
        List<String> sorted = new ArrayList<>(count.keySet());
        Collections.sort(sorted, (a, b) -> count.get(b) - count.get(a));
        codes.clear();
        codes.add("");
        codes.addAll(sorted);
        List<String> labels = new ArrayList<>();
        labels.add("🌐  " + allLabel + " (" + proxies.size() + ")");
        for (String c : sorted) {
            labels.add(Ui.flag(c) + "  " + Ui.countryName(view.getContext(), c, names.get(c)) + " (" + count.get(c) + ")");
        }
        Ui.fill(view, labels);
        view.setSelection(Math.max(0, codes.indexOf(selected)), false);
    }
}

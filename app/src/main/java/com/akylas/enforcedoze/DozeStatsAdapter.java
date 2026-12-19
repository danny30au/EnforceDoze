package com.akylas.enforcedoze;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Date;
import java.util.Objects;

/**
 * RecyclerView adapter for the Doze stats: summary header, day separators, and session cards.
 */
public class DozeStatsAdapter extends ListAdapter<DozeStatsCard, RecyclerView.ViewHolder> {

    static final int HIGH_DRAIN_PERCENT = 3;

    private static final int TYPE_SUMMARY = 0;
    private static final int TYPE_DAY = 1;
    private static final int TYPE_SESSION = 2;

    private static final DiffUtil.ItemCallback<DozeStatsCard> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(@NonNull DozeStatsCard oldItem, @NonNull DozeStatsCard newItem) {
                    if (oldItem instanceof DozeStatsCard.Summary && newItem instanceof DozeStatsCard.Summary) {
                        return true;
                    }
                    if (oldItem instanceof DozeStatsCard.Day oldDay && newItem instanceof DozeStatsCard.Day newDay) {
                        return Objects.equals(oldDay.day(), newDay.day());
                    }
                    if (oldItem instanceof DozeStatsCard.Session oldSession
                            && newItem instanceof DozeStatsCard.Session newSession) {
                        return oldSession.startMs() == newSession.startMs()
                                && oldSession.maintenance() == newSession.maintenance();
                    }
                    return false;
                }

                @Override
                public boolean areContentsTheSame(@NonNull DozeStatsCard oldItem, @NonNull DozeStatsCard newItem) {
                    return oldItem.equals(newItem);
                }
            };

    private boolean colorsInitialized = false;
    private int colorErrorContainer;
    private int colorOnErrorContainer;
    private int colorSecondaryContainer;
    private int colorOnSecondaryContainer;
    private int colorOnSurface;
    private int colorOutlineVariant;
    private int colorSurface;
    private int colorSurfaceVariant;
    private int maintenanceStrokePx;

    public DozeStatsAdapter() {
        super(DIFF_CALLBACK);
    }

    private void ensureThemeColors(@NonNull Context context) {
        if (colorsInitialized) {
            return;
        }
        colorsInitialized = true;
        colorErrorContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorErrorContainer, 0);
        colorOnErrorContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnErrorContainer, 0);
        colorSecondaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSecondaryContainer, 0);
        colorOnSecondaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSecondaryContainer, 0);
        colorOnSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, 0);
        colorOutlineVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, 0);
        colorSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, 0);
        colorSurfaceVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceVariant, 0);
        maintenanceStrokePx = Math.max(1, (int) context.getResources().getDisplayMetrics().density);
    }

    static class SummaryHolder extends RecyclerView.ViewHolder {
        final TextView totalTime, sessions, drainPerHour;

        SummaryHolder(@NonNull View itemView) {
            super(itemView);
            totalTime = itemView.findViewById(R.id.summaryTotalTime);
            sessions = itemView.findViewById(R.id.summarySessions);
            drainPerHour = itemView.findViewById(R.id.summaryDrainPerHour);
        }
    }

    static class DayHolder extends RecyclerView.ViewHolder {
        final TextView day;

        DayHolder(@NonNull View itemView) {
            super(itemView);
            day = itemView.findViewById(R.id.dayHeader);
        }
    }

    static class SessionHolder extends RecyclerView.ViewHolder {
        final View iconBackground;
        final ImageView icon;
        final TextView title, subtitle, drain;

        SessionHolder(@NonNull View itemView) {
            super(itemView);
            iconBackground = itemView.findViewById(R.id.iconBackground);
            icon = itemView.findViewById(R.id.icon);
            title = itemView.findViewById(R.id.title);
            subtitle = itemView.findViewById(R.id.subtitle);
            drain = itemView.findViewById(R.id.drain);
        }
    }

    @Override
    public int getItemViewType(int position) {
        DozeStatsCard card = getItem(position);
        if (card instanceof DozeStatsCard.Summary) {
            return TYPE_SUMMARY;
        }
        if (card instanceof DozeStatsCard.Day) {
            return TYPE_DAY;
        }
        return TYPE_SESSION;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context context = parent.getContext();
        ensureThemeColors(context);
        LayoutInflater inflater = LayoutInflater.from(context);
        if (viewType == TYPE_SUMMARY) {
            return new SummaryHolder(inflater.inflate(R.layout.list_item_doze_summary, parent, false));
        }
        if (viewType == TYPE_DAY) {
            return new DayHolder(inflater.inflate(R.layout.list_item_doze_day_header, parent, false));
        }
        return new SessionHolder(inflater.inflate(R.layout.list_item_doze_session, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        DozeStatsCard card = getItem(position);
        if (holder instanceof SummaryHolder h && card instanceof DozeStatsCard.Summary summary) {
            h.totalTime.setText(summary.totalTime());
            h.sessions.setText(summary.sessions());
            h.drainPerHour.setText(summary.drainPerHour());
        } else if (holder instanceof DayHolder h && card instanceof DozeStatsCard.Day day) {
            h.day.setText(day.day());
        } else if (holder instanceof SessionHolder h && card instanceof DozeStatsCard.Session session) {
            bindSession(h, session);
        }
    }

    private void bindSession(SessionHolder h, DozeStatsCard.Session session) {
        Context context = h.itemView.getContext();
        ensureThemeColors(context);
        boolean high = session.drain() >= HIGH_DRAIN_PERCENT;

        int container = high ? colorErrorContainer : colorSecondaryContainer;
        int onContainer = high ? colorOnErrorContainer : colorOnSecondaryContainer;

        h.iconBackground.setBackgroundTintList(ColorStateList.valueOf(container));
        h.icon.setImageResource(high ? R.drawable.ic_warning_24dp : R.drawable.ic_bolt_24dp);
        h.icon.setImageTintList(ColorStateList.valueOf(onContainer));
        h.drain.setText(session.drain() > 0
                ? context.getString(R.string.stats_drain_percent, session.drain())
                : context.getString(R.string.stats_drain_none));
        h.drain.setTextColor(high ? onContainer : colorOnSurface);

        String duration = formatDuration(context, session.endMs() - session.startMs());
        h.title.setText(session.maintenance() ? context.getString(R.string.stats_maintenance_title, duration) : duration);
        h.subtitle.setText(formatRange(context, session.startMs(), session.endMs()));

        MaterialCardView cardView = (MaterialCardView) h.itemView;
        cardView.setStrokeWidth(session.maintenance() ? maintenanceStrokePx : 0);
        cardView.setStrokeColor(colorOutlineVariant);
        cardView.setCardBackgroundColor(session.maintenance() ? colorSurface : colorSurfaceVariant);
        h.itemView.setContentDescription(context.getString(R.string.stats_session_description,
                h.title.getText(), h.subtitle.getText(), session.drain()));
    }

    static String formatDuration(Context context, long ms) {
        long totalMinutes = Math.max(0L, ms) / 60000L;
        long days = totalMinutes / (24L * 60L);
        long hours = (totalMinutes / 60L) % 24L;
        long minutes = totalMinutes % 60L;
        if (days > 0) {
            return context.getString(R.string.stats_duration_days_hours, days, hours);
        } else if (hours > 0) {
            return context.getString(R.string.stats_duration_hours_minutes, hours, minutes);
        } else if (totalMinutes > 0) {
            return context.getString(R.string.stats_duration_minutes, minutes);
        }
        return context.getString(R.string.stats_duration_under_minute);
    }

    static String formatRange(Context context, long startMs, long endMs) {
        java.text.DateFormat time = DateFormat.getTimeFormat(context);
        String start = time.format(new Date(startMs));
        String end = time.format(new Date(endMs));
        if (!sameDay(startMs, endMs)) {
            end = end + " (" + DateUtils.formatDateTime(context, endMs,
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_ALL) + ")";
        }
        return start + " – " + end;
    }

    static boolean sameDay(long a, long b) {
        ZoneId zone = ZoneId.systemDefault();
        return Instant.ofEpochMilli(a).atZone(zone).toLocalDate()
                .equals(Instant.ofEpochMilli(b).atZone(zone).toLocalDate());
    }

    public void clearAll() {
        submitList(Collections.emptyList());
    }
}

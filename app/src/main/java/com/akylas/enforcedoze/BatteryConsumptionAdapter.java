package com.akylas.enforcedoze;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.List;

public class BatteryConsumptionAdapter extends BaseAdapter {
    private final List<BatteryConsumptionItem> listData;
    private final LayoutInflater layoutInflater;

    public BatteryConsumptionAdapter(Context context, List<BatteryConsumptionItem> listData) {
        this.listData = listData;
        this.layoutInflater = LayoutInflater.from(context);
    }

    @Override
    public int getCount() {
        return listData.size();
    }

    @Override
    public BatteryConsumptionItem getItem(int position) {
        return listData.get(position);
    }

    @Override
    public long getItemId(int position) {
        return listData.get(position).timestampMs();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = layoutInflater.inflate(R.layout.list_row_layout_stats, parent, false);
            holder = new ViewHolder();
            holder.timestamp = convertView.findViewById(R.id.dozeStateTimestamp);
            holder.batteryPerc = convertView.findViewById(R.id.batteryLevel);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        BatteryConsumptionItem item = listData.get(position);
        String formattedTime = Utils.getDateCurrentTimeZone(item.timestampMs());
        String label = switch (item.eventType()) {
            case "EXIT" -> "Exited Doze mode at " + formattedTime;
            case "ENTER" -> "Entered Doze mode at " + formattedTime;
            case "EXIT_MAINTENANCE" -> "Exited Doze mode for maintenance at " + formattedTime;
            case "ENTER_MAINTENANCE" -> "Entered Doze mode after maintenance at " + formattedTime;
            default -> item.eventType() + " at " + formattedTime;
        };
        holder.timestamp.setText(label);
        holder.batteryPerc.setText("Battery level: " + item.batteryLevel() + "%");
        return convertView;
    }

    static class ViewHolder {
        TextView timestamp;
        TextView batteryPerc;
    }
}
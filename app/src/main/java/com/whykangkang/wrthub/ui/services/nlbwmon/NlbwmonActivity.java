package com.whykangkang.wrthub.ui.services.nlbwmon;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.whykangkang.wrthub.R;
import com.whykangkang.wrthub.api.ApiCallback;
import com.whykangkang.wrthub.api.ApiError;
import com.whykangkang.wrthub.api.NlbwmonApi;
import com.whykangkang.wrthub.util.Formatters;

/**
 * nlbwmon 流量监控:按设备汇总当前月库文件。
 *
 * 不走 nlbw 客户端(在 SZOP 上 socket 路径不通),直接解析库文件后聚合;
 * 展示是设备粒度(不再是 vnstat 的接口粒度),按总流量倒序。
 * 库文件按修改时间选取,不按手机时钟(SZOP 系统时钟比实际快一年多)。
 */
public class NlbwmonActivity extends AppCompatActivity {

    private SwipeRefreshLayout refresh;
    private LinearLayout summaryContainer;
    private LinearLayout hostsContainer;
    private TextView hostsFooter;
    private TextView statusLabel;
    private View content;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_nlbwmon);
        refresh = findViewById(R.id.refresh);
        summaryContainer = findViewById(R.id.summary_container);
        hostsContainer = findViewById(R.id.hosts_container);
        hostsFooter = findViewById(R.id.hosts_footer);
        statusLabel = findViewById(R.id.status_label);
        content = findViewById(R.id.content);
        refresh.setOnRefreshListener(this::load);
        load();
    }

    private void load() {
        NlbwmonApi.getSnapshot(new ApiCallback<NlbwmonApi.Snapshot>() {
            @Override
            public void onSuccess(NlbwmonApi.Snapshot snapshot) {
                refresh.setRefreshing(false);
                statusLabel.setVisibility(View.GONE);
                content.setVisibility(View.VISIBLE);
                render(snapshot);
            }

            @Override
            public void onFailure(ApiError error) {
                refresh.setRefreshing(false);
                content.setVisibility(View.GONE);
                statusLabel.setVisibility(View.VISIBLE);
                statusLabel.setText(error.getMessage() != null ? error.getMessage()
                        : getString(R.string.nlbwmon_load_failed));
            }
        });
    }

    private void render(NlbwmonApi.Snapshot snapshot) {
        summaryContainer.removeAllViews();
        summaryContainer.addView(valueRow(R.string.nlbwmon_total_down,
                Formatters.bytes(snapshot.totalDown)));
        summaryContainer.addView(separator());
        summaryContainer.addView(valueRow(R.string.nlbwmon_total_up,
                Formatters.bytes(snapshot.totalUp)));
        summaryContainer.addView(separator());
        summaryContainer.addView(valueRow(R.string.nlbwmon_hosts,
                String.valueOf(snapshot.hostCount)));
        summaryContainer.addView(separator());
        summaryContainer.addView(valueRow(R.string.nlbwmon_db,
                snapshot.dbFile.isEmpty() ? "—" : snapshot.dbFile));

        hostsContainer.removeAllViews();
        if (snapshot.hosts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.nlbwmon_empty);
            empty.setTextColor(getColor(R.color.label_secondary));
            empty.setTextSize(15);
            int pad = dp(16);
            empty.setPadding(pad, pad, pad, pad);
            hostsContainer.addView(empty);
        } else {
            for (int i = 0; i < snapshot.hosts.size(); i++) {
                hostsContainer.addView(hostRow(snapshot.hosts.get(i)));
                if (i < snapshot.hosts.size() - 1) hostsContainer.addView(separator());
            }
        }
        hostsFooter.setText(R.string.nlbwmon_footer);
    }

    private View valueRow(int labelRes, String value) {
        View row = LayoutInflater.from(this)
                .inflate(R.layout.view_value_row, summaryContainer, false);
        ((TextView) row.findViewById(R.id.row_label)).setText(labelRes);
        ((TextView) row.findViewById(R.id.row_value)).setText(value);
        return row;
    }

    private View hostRow(NlbwmonApi.Host host) {
        View row = LayoutInflater.from(this)
                .inflate(R.layout.item_samba_share, hostsContainer, false);
        TextView name = row.findViewById(R.id.share_name);
        TextView detail = row.findViewById(R.id.share_path);
        name.setText(host.ip.isEmpty() ? host.mac : host.ip);
        detail.setText(getString(R.string.nlbwmon_host_detail,
                host.mac, Formatters.bytes(host.downBytes),
                Formatters.bytes(host.upBytes), host.conns));
        return row;
    }

    private View separator() {
        View line = new View(this);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.setMarginStart(dp(16));
        line.setLayoutParams(lp);
        line.setBackgroundColor(getColor(R.color.separator));
        return line;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

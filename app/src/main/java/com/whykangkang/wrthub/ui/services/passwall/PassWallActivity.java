package com.whykangkang.wrthub.ui.services.passwall;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.whykangkang.wrthub.R;
import com.whykangkang.wrthub.api.ApiCallback;
import com.whykangkang.wrthub.api.ApiError;
import com.whykangkang.wrthub.api.PassWallApi;

/**
 * PassWall 客户端一期:状态展示 + 总开关 + 当前节点切换 + 重启。
 *
 * 展示口径(以 SZOP 实测为准):
 *  - enabled='0' 且 tcp/udp 模式 disable 是「客户端关着」的正常状态,显示「未启用」,
 *    不要当成错误;SOCKS 可能仍开着,单独一行展示,不跟总开关混在一起;
 *  - 节点只展示 remarks(密钥在段里,App 不读不写),点节点行即切换当前节点。
 * 节点增删改、订阅更新、分流规则编辑是二期,这里不做。
 */
public class PassWallActivity extends AppCompatActivity {

    private PassWallApi.Status status;

    private SwipeRefreshLayout refresh;
    private LinearLayout globalContainer;
    private LinearLayout nodesContainer;
    private TextView nodesFooter;
    private TextView statusLabel;
    private View content;
    private boolean suppressSwitchCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_passwall);
        refresh = findViewById(R.id.refresh);
        globalContainer = findViewById(R.id.global_container);
        nodesContainer = findViewById(R.id.nodes_container);
        nodesFooter = findViewById(R.id.nodes_footer);
        statusLabel = findViewById(R.id.status_label);
        content = findViewById(R.id.content);
        refresh.setOnRefreshListener(this::load);
        findViewById(R.id.btn_restart).setOnClickListener(v -> {
            refresh.setRefreshing(true);
            PassWallApi.restart(new ApiCallback<Boolean>() {
                @Override
                public void onSuccess(Boolean ok) {
                    load();
                }

                @Override
                public void onFailure(ApiError error) {
                    load();
                }
            });
        });
        load();
    }

    private void load() {
        PassWallApi.getStatus(new ApiCallback<PassWallApi.Status>() {
            @Override
            public void onSuccess(PassWallApi.Status value) {
                refresh.setRefreshing(false);
                status = value;
                statusLabel.setVisibility(View.GONE);
                content.setVisibility(View.VISIBLE);
                render();
            }

            @Override
            public void onFailure(ApiError error) {
                refresh.setRefreshing(false);
                content.setVisibility(View.GONE);
                statusLabel.setVisibility(View.VISIBLE);
                statusLabel.setText(friendlyMessage(error));
            }
        });
    }

    private String friendlyMessage(ApiError error) {
        if (error.getType() == ApiError.Type.CONFIG_NOT_FOUND) {
            return getString(R.string.passwall_not_configured);
        }
        return error.getMessage() != null ? error.getMessage()
                : getString(R.string.passwall_load_failed);
    }

    private void render() {
        globalContainer.removeAllViews();

        View toggleRow = LayoutInflater.from(this)
                .inflate(R.layout.view_switch_row, globalContainer, false);
        ((TextView) toggleRow.findViewById(R.id.row_label)).setText(R.string.passwall_enable);
        SwitchMaterial toggle = toggleRow.findViewById(R.id.row_switch);
        suppressSwitchCallback = true;
        toggle.setChecked(status.enabled);
        suppressSwitchCallback = false;
        toggle.setOnCheckedChangeListener((btn, checked) -> {
            if (suppressSwitchCallback) return;
            PassWallApi.setEnabled(checked, status.globalSection, new ApiCallback<Boolean>() {
                @Override
                public void onSuccess(Boolean ok) {
                    load();
                }

                @Override
                public void onFailure(ApiError err) {
                    error(friendlyMessage(err));
                    suppressSwitchCallback = true;
                    toggle.setChecked(status.enabled);
                    suppressSwitchCallback = false;
                }
            });
        });
        globalContainer.addView(toggleRow);
        globalContainer.addView(separator());
        globalContainer.addView(valueRow(R.string.passwall_status,
                status.enabled ? getString(R.string.passwall_enabled_value)
                        : getString(R.string.passwall_disabled_value)));
        globalContainer.addView(separator());
        globalContainer.addView(valueRow(R.string.passwall_node,
                status.nodeRemarks.isEmpty() ? "—" : status.nodeRemarks));
        globalContainer.addView(separator());
        globalContainer.addView(valueRow(R.string.passwall_socks,
                status.socksEnabled
                        ? getString(R.string.passwall_socks_on, status.socksPort)
                        : getString(R.string.passwall_disabled_value)));
        globalContainer.addView(separator());
        globalContainer.addView(valueRow(R.string.passwall_tcp_mode, modeText(status.tcpMode)));
        globalContainer.addView(separator());
        globalContainer.addView(valueRow(R.string.passwall_udp_mode, modeText(status.udpMode)));
        globalContainer.addView(separator());
        globalContainer.addView(valueRow(R.string.passwall_dns,
                status.dnsShunt.isEmpty() ? "—" : status.dnsShunt));

        nodesContainer.removeAllViews();
        if (status.nodes.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.passwall_empty_nodes);
            empty.setTextColor(getColor(R.color.label_secondary));
            empty.setTextSize(15);
            int pad = dp(16);
            empty.setPadding(pad, pad, pad, pad);
            nodesContainer.addView(empty);
        } else {
            for (int i = 0; i < status.nodes.size(); i++) {
                nodesContainer.addView(nodeRow(status.nodes.get(i)));
                if (i < status.nodes.size() - 1) nodesContainer.addView(separator());
            }
        }
        nodesFooter.setText(R.string.passwall_nodes_footer);
    }

    /** disable 是模式值本身,不是空值,展示成「关闭」别原样贴英文 */
    private String modeText(String mode) {
        if (mode == null || mode.isEmpty()) return "—";
        if ("disable".equals(mode)) return getString(R.string.passwall_mode_off);
        return mode;
    }

    private View valueRow(int labelRes, String value) {
        View row = LayoutInflater.from(this)
                .inflate(R.layout.view_value_row, globalContainer, false);
        ((TextView) row.findViewById(R.id.row_label)).setText(labelRes);
        ((TextView) row.findViewById(R.id.row_value)).setText(value);
        return row;
    }

    private View nodeRow(PassWallApi.Node node) {
        View row = LayoutInflater.from(this)
                .inflate(R.layout.item_samba_share, nodesContainer, false);
        TextView name = row.findViewById(R.id.share_name);
        TextView detail = row.findViewById(R.id.share_path);
        boolean current = node.id.equals(status.node);
        name.setText(current
                ? getString(R.string.passwall_current_suffix, node.displayName())
                : node.displayName());
        name.setTextColor(getColor(current
                ? R.color.label_primary : R.color.label_secondary));
        detail.setText(node.id);
        row.setOnClickListener(v -> {
            if (current) return;
            PassWallApi.setNode(node.id, status.globalSection, new ApiCallback<Boolean>() {
                @Override
                public void onSuccess(Boolean ok) {
                    load();
                }

                @Override
                public void onFailure(ApiError err) {
                    error(friendlyMessage(err));
                }
            });
        });
        return row;
    }

    private void error(String message) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.passwall_action_failed)
                .setMessage(message)
                .setPositiveButton(R.string.ok, null)
                .show();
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

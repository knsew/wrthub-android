package com.whykangkang.wrthub.ui.services.ratelimit;

import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.whykangkang.wrthub.R;
import com.whykangkang.wrthub.api.ApiCallback;
import com.whykangkang.wrthub.api.ApiError;
import com.whykangkang.wrthub.api.EqosplusApi;
import com.whykangkang.wrthub.api.OpenWrtApi;
import com.whykangkang.wrthub.model.ConnectedDevice;
import com.whykangkang.wrthub.model.EqosplusDevice;
import com.whykangkang.wrthub.model.EqosplusGlobal;
import com.whykangkang.wrthub.ui.devices.ConnectedDeviceLoader;
import com.whykangkang.wrthub.util.NetworkUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 设备限速(luci-app-eqosplus),替代已不在 SZOP 上的 luci-app-eqos。
 *
 *  - 总开关 + WAN 总带宽 + 绑定接口(只展示)
 *  - 每台设备一条上/下行上限,可从已连接设备里挑,省得手打 IP
 *  - eqosplus 的三个特殊点:mac 字段实际是 IP 或 IP 区间(标签写「IP / IP 段」);
 *    上下行单位 Mbit/s 且允许小数(按字符串存取);改完必须重启 eqosplus 重建
 *    qdisc 才生效(由 EqosplusApi 的 apply 链路处理)
 *  - 时段窗口(timestart/timeend/week)一期不做时间编辑,编辑时原样写回
 */
public class DeviceRateLimitActivity extends AppCompatActivity {

    private EqosplusGlobal global = EqosplusGlobal.defaults();
    private String globalSection = "";
    private final List<EqosplusDevice> devices = new ArrayList<>();
    private boolean loaded;

    private SwipeRefreshLayout refresh;
    private LinearLayout globalContainer;
    private LinearLayout devicesContainer;
    private TextView devicesFooter;
    private TextView statusLabel;
    private View content;
    private boolean suppressSwitchCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_rate_limit);
        refresh = findViewById(R.id.refresh);
        globalContainer = findViewById(R.id.global_container);
        devicesContainer = findViewById(R.id.devices_container);
        devicesFooter = findViewById(R.id.devices_footer);
        statusLabel = findViewById(R.id.status_label);
        content = findViewById(R.id.content);
        refresh.setOnRefreshListener(this::loadSettings);
        findViewById(R.id.btn_add).setOnClickListener(v -> addDeviceTapped());
        loadSettings();
    }

    // =====================================================================
    // 数据
    // =====================================================================

    private void loadSettings() {
        EqosplusApi.getSettings(new ApiCallback<EqosplusApi.EqosplusSettings>() {
            @Override
            public void onSuccess(EqosplusApi.EqosplusSettings settings) {
                refresh.setRefreshing(false);
                global = settings.global;
                globalSection = settings.globalSection;
                devices.clear();
                devices.addAll(settings.devices);
                loaded = true;
                statusLabel.setVisibility(View.GONE);
                content.setVisibility(View.VISIBLE);
                render();
            }

            @Override
            public void onFailure(ApiError error) {
                refresh.setRefreshing(false);
                loaded = false;
                content.setVisibility(View.GONE);
                statusLabel.setVisibility(View.VISIBLE);
                statusLabel.setText(friendlyMessage(error));
            }
        });
    }

    /** uci 读不到 eqosplus 配置,最常见的原因是插件没装 */
    private String friendlyMessage(ApiError error) {
        if (error.getType() == ApiError.Type.CONFIG_NOT_FOUND) {
            return getString(R.string.eqos_not_configured);
        }
        return error.getMessage() != null ? error.getMessage() : getString(R.string.eqos_load_failed);
    }

    // =====================================================================
    // 渲染
    // =====================================================================

    private void render() {
        globalContainer.removeAllViews();

        View toggleRow = LayoutInflater.from(this)
                .inflate(R.layout.view_switch_row, globalContainer, false);
        ((TextView) toggleRow.findViewById(R.id.row_label)).setText(R.string.eqos_enable);
        SwitchMaterial toggle = toggleRow.findViewById(R.id.row_switch);
        suppressSwitchCallback = true;
        toggle.setChecked(global.enabled);
        suppressSwitchCallback = false;
        toggle.setOnCheckedChangeListener((btn, checked) -> {
            if (suppressSwitchCallback) return;
            EqosplusGlobal next = new EqosplusGlobal(checked,
                    global.download, global.upload, global.ifname);
            saveGlobal(next, ok -> {
                if (!ok) {
                    suppressSwitchCallback = true;
                    toggle.setChecked(global.enabled);
                    suppressSwitchCallback = false;
                }
            });
        });
        globalContainer.addView(toggleRow);
        globalContainer.addView(separator());
        globalContainer.addView(bandwidthRow(true));
        globalContainer.addView(separator());
        globalContainer.addView(bandwidthRow(false));
        if (global.ifname != null && !global.ifname.isEmpty()) {
            globalContainer.addView(separator());
            View ifaceRow = LayoutInflater.from(this)
                    .inflate(R.layout.view_value_row, globalContainer, false);
            ((TextView) ifaceRow.findViewById(R.id.row_label))
                    .setText(R.string.eqos_ifname);
            ((TextView) ifaceRow.findViewById(R.id.row_value)).setText(global.ifname);
            globalContainer.addView(ifaceRow);
        }

        devicesContainer.removeAllViews();
        if (devices.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.eqos_empty);
            empty.setTextColor(getColor(R.color.label_secondary));
            empty.setTextSize(15);
            int pad = dp(16);
            empty.setPadding(pad, pad, pad, pad);
            devicesContainer.addView(empty);
            devicesFooter.setText(R.string.eqos_unit_hint);
        } else {
            for (int i = 0; i < devices.size(); i++) {
                devicesContainer.addView(deviceRow(devices.get(i)));
                if (i < devices.size() - 1) devicesContainer.addView(separator());
            }
            devicesFooter.setText(R.string.eqos_devices_footer);
        }
    }

    private View bandwidthRow(boolean isDownload) {
        View row = LayoutInflater.from(this)
                .inflate(R.layout.view_value_row, globalContainer, false);
        ((TextView) row.findViewById(R.id.row_label))
                .setText(isDownload ? R.string.eqos_wan_down : R.string.eqos_wan_up);
        ((TextView) row.findViewById(R.id.row_value)).setText(
                (isDownload ? global.download : global.upload) + " Mbit/s");
        row.setOnClickListener(v -> editBandwidth(isDownload));
        return row;
    }

    private View deviceRow(EqosplusDevice device) {
        View row = LayoutInflater.from(this)
                .inflate(R.layout.item_samba_share, devicesContainer, false);
        TextView name = row.findViewById(R.id.share_name);
        TextView detail = row.findViewById(R.id.share_path);
        // 网页端可以单独停用某条规则而不删除,这里如实标出来
        name.setText(device.enabled ? device.displayName()
                : getString(R.string.eqos_disabled_suffix, device.displayName()));
        name.setTextColor(getColor(device.enabled
                ? R.color.label_primary : R.color.label_secondary));
        String addrPart = device.displayName().equals(device.address)
                ? "" : device.address + "   ";
        detail.setText(addrPart + "↓ " + device.download + "  ↑ " + device.upload + " Mbit/s");
        row.setOnClickListener(v -> editDevice(device, false));
        row.setOnLongClickListener(v -> {
            confirmDelete(device);
            return true;
        });
        return row;
    }

    // =====================================================================
    // 全局设置
    // =====================================================================

    private void editBandwidth(boolean isDownload) {
        String current = isDownload ? global.download : global.upload;
        EditText input = decimalInput(current);
        new MaterialAlertDialogBuilder(this)
                .setTitle(isDownload ? R.string.eqos_wan_down : R.string.eqos_wan_up)
                .setMessage(R.string.eqos_bandwidth_hint)
                .setView(wrap(input))
                .setPositiveButton(R.string.ok, (d, w) -> {
                    double value = parseDouble(input.getText().toString());
                    if (value <= 0) {
                        error(getString(R.string.eqos_positive_required));
                        return;
                    }
                    EqosplusGlobal next = new EqosplusGlobal(global.enabled,
                            isDownload ? input.getText().toString().trim() : global.download,
                            isDownload ? global.upload : input.getText().toString().trim(),
                            global.ifname);
                    saveGlobal(next, ok -> {
                    });
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private interface Done {
        void onDone(boolean ok);
    }

    private void saveGlobal(EqosplusGlobal next, Done done) {
        EqosplusApi.saveGlobal(next, globalSection, new ApiCallback<Boolean>() {
            @Override
            public void onSuccess(Boolean ok) {
                global = next;
                render();
                done.onDone(true);
            }

            @Override
            public void onFailure(ApiError err) {
                error(friendlyMessage(err));
                done.onDone(false);
            }
        });
    }

    // =====================================================================
    // 设备增删改
    // =====================================================================

    private void addDeviceTapped() {
        if (!loaded) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.eqos_add_device)
                .setItems(new CharSequence[]{
                        getString(R.string.eqos_pick_connected),
                        getString(R.string.eqos_enter_ip)
                }, (d, which) -> {
                    if (which == 0) {
                        pickFromConnectedDevices();
                    } else {
                        editDevice(null, true);
                    }
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    /** 手机上敲 IP 太费劲,直接从租约列表里挑 */
    private void pickFromConnectedDevices() {
        new ConnectedDeviceLoader(OpenWrtApi.getInstance(), NetworkUtils.getLocalIpv4(this))
                .load(all -> {
                    // 已经限速过的不再列出来
                    Set<String> limited = new HashSet<>();
                    for (EqosplusDevice d : devices) limited.add(d.address);
                    List<ConnectedDevice> candidates = new ArrayList<>();
                    for (ConnectedDevice d : all) {
                        if (d.ipAddress == null || limited.contains(d.ipAddress)) continue;
                        candidates.add(d);
                        if (candidates.size() >= 20) break;
                    }
                    if (candidates.isEmpty()) {
                        error(getString(R.string.eqos_no_candidates));
                        return;
                    }
                    CharSequence[] labels = new CharSequence[candidates.size()];
                    for (int i = 0; i < candidates.size(); i++) {
                        ConnectedDevice d = candidates.get(i);
                        labels[i] = d.getPrimaryTitle().equals(d.ipAddress)
                                ? d.ipAddress : d.getPrimaryTitle() + " · " + d.ipAddress;
                    }
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.eqos_pick_title)
                            .setItems(labels, (dialog, which) -> {
                                ConnectedDevice d = candidates.get(which);
                                EqosplusDevice prefilled = new EqosplusDevice();
                                prefilled.address = d.ipAddress;
                                prefilled.comment = d.getPrimaryTitle().equals(d.ipAddress)
                                        ? "" : d.getPrimaryTitle();
                                editDevice(prefilled, true);
                            })
                            .setNegativeButton(R.string.action_cancel, null)
                            .show();
                });
    }

    /** existing == null 表示手动新增;creating 用于区分「从连接设备预填」也是新增 */
    private void editDevice(EqosplusDevice existing, boolean creating) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        form.setPadding(pad, dp(8), pad, 0);

        EditText comment = textInput(getString(R.string.eqos_comment_hint),
                existing != null ? existing.comment : "");
        EditText address = textInput(getString(R.string.eqos_ip_hint),
                existing != null ? existing.address : "");
        // 已有条目的地址就是 uci 里的匹配键,改它等于换一台设备,容易误操作
        address.setEnabled(creating);
        EditText down = decimalInput(existing != null ? existing.download : "");
        down.setHint(R.string.eqos_down_hint);
        EditText up = decimalInput(existing != null ? existing.upload : "");
        up.setHint(R.string.eqos_up_hint);
        SwitchMaterial enableSwitch = new SwitchMaterial(this);
        enableSwitch.setText(R.string.eqos_enable);
        enableSwitch.setChecked(existing == null || existing.enabled);
        form.addView(comment);
        form.addView(address);
        form.addView(down);
        form.addView(up);
        form.addView(enableSwitch);

        new MaterialAlertDialogBuilder(this)
                .setTitle(creating ? R.string.eqos_add_device : R.string.eqos_edit_device)
                .setMessage(R.string.eqos_device_hint)
                .setView(form)
                .setPositiveButton(R.string.btn_save, (d, w) -> {
                    String addressText = address.getText().toString().trim();
                    double downValue = parseDouble(down.getText().toString());
                    double upValue = parseDouble(up.getText().toString());
                    if (!isValidIpOrRange(addressText)) {
                        error(getString(R.string.eqos_invalid_ip));
                        return;
                    }
                    // eqosplus 允许小数,但两个方向都必须填且大于 0
                    if (downValue <= 0 || upValue <= 0) {
                        error(getString(R.string.eqos_both_required));
                        return;
                    }
                    EqosplusDevice device = new EqosplusDevice();
                    device.section = existing != null ? existing.section : "";
                    device.enabled = enableSwitch.isChecked();
                    device.address = addressText;
                    device.download = down.getText().toString().trim();
                    device.upload = up.getText().toString().trim();
                    device.comment = comment.getText().toString().trim();
                    // 时段窗口一期不编辑,原样带回;新建时空着走插件默认值
                    if (existing != null) {
                        device.timestart = existing.timestart;
                        device.timeend = existing.timeend;
                        device.week = existing.week;
                    }
                    if (creating) {
                        createDevice(device);
                    } else {
                        saveDevice(device);
                    }
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void createDevice(EqosplusDevice device) {
        EqosplusApi.addDevice(device, new ApiCallback<String>() {
            @Override
            public void onSuccess(String section) {
                loadSettings();
            }

            @Override
            public void onFailure(ApiError err) {
                error(friendlyMessage(err));
            }
        });
    }

    private void saveDevice(EqosplusDevice device) {
        EqosplusApi.updateDevice(device, new ApiCallback<Boolean>() {
            @Override
            public void onSuccess(Boolean ok) {
                loadSettings();
            }

            @Override
            public void onFailure(ApiError err) {
                error(friendlyMessage(err));
            }
        });
    }

    private void confirmDelete(EqosplusDevice device) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.eqos_remove_title)
                .setMessage(getString(R.string.eqos_remove_msg, device.displayName()))
                .setPositiveButton(R.string.ok, (d, w) ->
                        EqosplusApi.deleteDevice(device.section, new ApiCallback<Boolean>() {
                            @Override
                            public void onSuccess(Boolean ok) {
                                loadSettings();
                            }

                            @Override
                            public void onFailure(ApiError err) {
                                error(friendlyMessage(err));
                            }
                        }))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    // =====================================================================
    // 工具
    // =====================================================================

    /** 单个 IP 或 IP 区间(如 192.168.10.10-192.168.10.200) */
    static boolean isValidIpOrRange(String s) {
        if (s == null || s.isEmpty()) return false;
        String[] parts = s.split("-", -1);
        if (parts.length > 2) return false;
        for (String part : parts) {
            if (!isValidIPv4(part.trim())) return false;
        }
        return true;
    }

    static boolean isValidIPv4(String s) {
        if (s == null) return false;
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) return false;
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) return false;
            }
            int v = Integer.parseInt(part);
            if (v < 0 || v > 255) return false;
        }
        return true;
    }

    private static double parseDouble(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private EditText decimalInput(String value) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(value);
        return e;
    }

    private EditText textInput(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        return e;
    }

    private View wrap(View child) {
        LinearLayout box = new LinearLayout(this);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);
        box.addView(child, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private void error(String message) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.eqos_action_failed)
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

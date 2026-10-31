package com.whykangkang.wrthub.ui.settings;

import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.whykangkang.wrthub.R;
import com.whykangkang.wrthub.api.AiAssistant;

/**
 * 设置 → AI 助手。
 *
 * 使用用户自己配置的本地 LLM 服务(OpenAI 兼容接口),不再内置云端厂商地址。
 * 打开开关时要求填服务地址与模型名,**校验通过才真正开启**;
 * API Key 可选,本地服务不要求鉴权时留空即可。关闭时删除保存的 Key,
 * 服务地址与模型保留,重开时不用重填。
 */
public class AiSettingsActivity extends AppCompatActivity {

    private LinearLayout rows;
    private boolean validating;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_settings);
        rows = findViewById(R.id.ai_rows);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    // =====================================================================
    // 表格
    // =====================================================================

    private void render() {
        rows.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        boolean enabled = AiAssistant.isEnabled(this);

        // 启用开关;校验中换成转圈 + 「正在验证…」
        View toggleRow = inflater.inflate(R.layout.view_switch_row, rows, false);
        ((TextView) toggleRow.findViewById(R.id.row_label)).setText(R.string.ai_enable);
        SwitchMaterial toggle = toggleRow.findViewById(R.id.row_switch);
        if (validating) {
            toggle.setVisibility(View.GONE);
            TextView verifying = new TextView(this);
            verifying.setText(R.string.ai_verifying);
            verifying.setTextColor(getColor(R.color.label_secondary));
            verifying.setTextSize(16);
            ((LinearLayout) toggleRow).addView(verifying);
            ProgressBar spinner = new ProgressBar(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(20), dp(20));
            lp.leftMargin = dp(8);
            ((LinearLayout) toggleRow).addView(spinner, lp);
        } else {
            toggle.setChecked(enabled);
            toggle.setOnCheckedChangeListener((b, checked) -> {
                if (checked) {
                    // 先弹回去,等配置校验通过再真正打开
                    b.setChecked(false);
                    promptConfig(null);
                } else {
                    confirmDisable();
                }
            });
        }
        rows.addView(toggleRow);
        if (!enabled) return;

        rows.addView(separator());
        rows.addView(valueRow(getString(R.string.ai_base_url),
                AiAssistant.baseUrl(this), true, () -> promptConfig(null)));
        rows.addView(separator());
        rows.addView(valueRow(getString(R.string.ai_model),
                AiAssistant.model(this), true, () -> promptConfig(null)));
        rows.addView(separator());
        String masked = AiAssistant.maskedKey(this);
        View keyRow = valueRow(getString(R.string.ai_api_key),
                masked == null ? getString(R.string.ai_key_not_set) : masked,
                true, () -> promptConfig(null));
        ((TextView) keyRow.findViewById(R.id.row_value)).setTypeface(Typeface.MONOSPACE);
        rows.addView(keyRow);
    }

    private View valueRow(String label, String value, boolean chevron, Runnable onClick) {
        View row = LayoutInflater.from(this).inflate(R.layout.view_value_row, rows, false);
        ((TextView) row.findViewById(R.id.row_label)).setText(label);
        ((TextView) row.findViewById(R.id.row_value)).setText(value == null ? "" : value);
        // view_value_row 最后一个子视图是箭头
        ViewGroup group = (ViewGroup) row;
        group.getChildAt(group.getChildCount() - 1).setVisibility(chevron ? View.VISIBLE : View.GONE);
        if (onClick != null) {
            row.setOnClickListener(v -> {
                if (!validating) onClick.run();
            });
        } else {
            row.setBackground(null);
        }
        return row;
    }

    private View separator() {
        View line = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.setMarginStart(dp(16));
        line.setLayoutParams(lp);
        line.setBackgroundColor(getColor(R.color.separator));
        return line;
    }

    // =====================================================================
    // 配置
    // =====================================================================

    /** 三个输入框一次填完:服务地址与模型必填,Key 可空。Key 留空时沿用已保存的 Key。 */
    private void promptConfig(String error) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);

        EditText baseField = new EditText(this);
        baseField.setHint(R.string.ai_base_url_hint);
        baseField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        baseField.setSingleLine(true);
        if (AiAssistant.baseUrl(this) != null) baseField.setText(AiAssistant.baseUrl(this));
        box.addView(baseField);

        EditText modelField = new EditText(this);
        modelField.setHint(R.string.ai_model_hint);
        modelField.setSingleLine(true);
        modelField.setText(AiAssistant.model(this));
        box.addView(modelField);

        boolean hasKey = AiAssistant.apiKey(this) != null;
        EditText keyField = new EditText(this);
        keyField.setHint(hasKey ? R.string.ai_key_keep : R.string.ai_key_hint_optional);
        keyField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyField.setSingleLine(true);
        box.addView(keyField);

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.ai_config_title)
                .setView(box)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.ai_verify_enable, (d, w) -> {
                    String base = baseField.getText().toString().trim();
                    String model = modelField.getText().toString().trim();
                    String keyText = keyField.getText().toString().trim();
                    if (base.isEmpty()) {
                        promptConfig(getString(R.string.ai_base_url_empty));
                        return;
                    }
                    if (model.isEmpty()) {
                        promptConfig(getString(R.string.ai_model_empty));
                        return;
                    }
                    // Key 留空 = 沿用已保存的 Key(没有则是不设 Key)
                    String key = keyText.isEmpty() ? AiAssistant.apiKey(this) : keyText;
                    validate(base, model, key);
                });
        if (error != null) builder.setMessage(error);
        builder.show();
        baseField.requestFocus();
    }

    private void validate(String base, String model, String key) {
        boolean wasEnabled = AiAssistant.isEnabled(this);
        validating = true;
        render();
        AiAssistant.validate(base, key, new AiAssistant.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                validating = false;
                AiAssistant.enable(AiSettingsActivity.this, base, model, key);
                if (isFinishing()) return;
                render();
                alert(getString(wasEnabled ? R.string.ai_config_saved : R.string.ai_enabled_done));
            }

            @Override
            public void onFailure(AiAssistant.AiError error) {
                validating = false;
                if (isFinishing()) return;
                // 失败时不动原来的设置
                render();
                // 重新弹配置框,免得要重新填地址和模型
                promptConfig(getString(R.string.ai_verify_failed,
                        error.message(AiSettingsActivity.this)));
            }
        });
    }

    private void confirmDisable() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.ai_disable_title)
                .setMessage(R.string.ai_disable_message)
                .setNegativeButton(R.string.action_cancel, (d, w) -> render())
                .setOnCancelListener(d -> render())
                .setPositiveButton(R.string.ai_disable, (d, w) -> {
                    AiAssistant.disable(this);
                    render();
                })
                .show();
    }

    private void alert(String message) {
        new MaterialAlertDialogBuilder(this)
                .setMessage(message)
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

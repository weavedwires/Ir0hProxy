package su.weavedwires.iroh.vpn.activity.main;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.function.Consumer;

import su.weavedwires.iroh.vpn.R;
import su.weavedwires.iroh.vpn.model.IrohSocksLink;

public final class SubscriptionDialog {
    private static final String HTTP_PREFIX = "http";

    private SubscriptionDialog() {
    }

    public static void showAdd(Context context, Consumer<String> onValue) {
        View content = LayoutInflater.from(context).inflate(R.layout.dialog_subscription, null, false);
        TextInputEditText input = content.findViewById(R.id.subscription_input);
        input.setText(clipboardLink(context));

        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.add_subscription)
                .setView(content)
                .setPositiveButton(R.string.add, (dialog, which) -> submit(input, onValue))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    public static void showRename(Context context, String initial, Consumer<String> onValue) {
        View content = LayoutInflater.from(context).inflate(R.layout.dialog_subscription, null, false);
        TextInputLayout layout = content.findViewById(R.id.subscription_input_layout);
        layout.setHint(context.getString(R.string.connection_name));
        TextInputEditText input = content.findViewById(R.id.subscription_input);
        input.setText(initial);

        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.rename)
                .setView(content)
                .setPositiveButton(R.string.save, (dialog, which) -> submit(input, onValue))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void submit(TextInputEditText input, Consumer<String> onValue) {
        String value = input.getText() == null ? "" : input.getText().toString().trim();
        if (!value.isEmpty()) {
            onValue.accept(value);
        }
    }

    private static String clipboardLink(Context context) {
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = clipboard != null ? clipboard.getPrimaryClip() : null;
        if (clip == null || clip.getItemCount() == 0) {
            return "";
        }
        String text = clip.getItemAt(0).coerceToText(context).toString().trim();
        return isLink(text) ? text : "";
    }

    private static boolean isLink(String value) {
        return IrohSocksLink.matches(value) || value.toLowerCase().startsWith(HTTP_PREFIX);
    }
}

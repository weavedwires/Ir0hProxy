package su.weavedwires.iroh.vpn.repository;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import java.io.IOException;
import java.security.GeneralSecurityException;

import su.weavedwires.iroh.vpn.constant.Constant;

public final class SecurePrefs {
    private SecurePrefs() {
    }

    public static SharedPreferences get(Context context) {
        try {
            return encrypted(context);
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            return context.getSharedPreferences(Constant.CONNECTIONS_PREFS, Context.MODE_PRIVATE);
        }
    }

    @SuppressWarnings("deprecation")
    private static SharedPreferences encrypted(Context context) throws GeneralSecurityException, IOException {
        MasterKey masterKey = new MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build();
        return EncryptedSharedPreferences.create(
                context,
                Constant.CONNECTIONS_PREFS,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
    }
}

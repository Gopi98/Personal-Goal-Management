package io.github.gopi98.driveos;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.CancellationSignal;

import androidx.annotation.NonNull;
import androidx.credentials.ClearCredentialStateRequest;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.ClearCredentialException;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.NoCredentialException;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "NativeGoogleAuth")
public class GoogleAuthPlugin extends Plugin {
    private static final String PREFS_NAME = "drive_os_auth_prefs";
    private static final String KEY_PENDING_ID_TOKEN = "pending_id_token";
    private static final String KEY_PENDING_ACCESS_TOKEN = "pending_access_token";
    private static final String KEY_PENDING_ERROR = "pending_error";

    private static WeakReference<GoogleAuthPlugin> activeInstance = new WeakReference<>(null);
    private final Executor executor = Executors.newSingleThreadExecutor();

    @Override
    public void load() {
        super.load();
        activeInstance = new WeakReference<>(this);
    }

    private static Map<String, String> parseParams(String raw) {
        Map<String, String> map = new HashMap<>();
        if (raw == null || raw.isEmpty()) return map;
        String[] pairs = raw.split("&");
        for (String pair : pairs) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = Uri.decode(pair.substring(0, idx));
                String v = Uri.decode(pair.substring(idx + 1));
                map.put(k, v);
            }
        }
        return map;
    }

    public static boolean handleDeepLinkUri(Context context, Uri uri) {
        if (context == null || uri == null) return false;
        if (!"driveos".equalsIgnoreCase(uri.getScheme()) || !"auth".equalsIgnoreCase(uri.getHost())) {
            return false;
        }

        Map<String, String> params = new HashMap<>();
        params.putAll(parseParams(uri.getEncodedQuery()));
        params.putAll(parseParams(uri.getEncodedFragment()));

        String idToken = params.get("idToken") != null ? params.get("idToken") : "";
        String accessToken = params.get("accessToken") != null ? params.get("accessToken") : "";
        String error = params.get("error") != null ? params.get("error") : "";

        if (idToken.isEmpty() && accessToken.isEmpty() && error.isEmpty()) {
            return false;
        }

        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
            .putString(KEY_PENDING_ID_TOKEN, idToken)
            .putString(KEY_PENDING_ACCESS_TOKEN, accessToken)
            .putString(KEY_PENDING_ERROR, error)
            .apply();

        GoogleAuthPlugin plugin = activeInstance.get();
        if (plugin != null) {
            JSObject data = new JSObject();
            data.put("hasPending", true);
            data.put("idToken", idToken);
            data.put("accessToken", accessToken);
            data.put("error", error);
            Activity activity = plugin.getActivity();
            if (activity != null) {
                activity.runOnUiThread(() -> plugin.notifyListeners("browserAuthReceived", data));
            } else {
                plugin.notifyListeners("browserAuthReceived", data);
            }
        }
        return true;
    }

    private String resolveWebClientId(PluginCall call) {
        String passed = call.getString("webClientId", "");
        if (passed != null && !passed.trim().isEmpty()) {
            return passed.trim();
        }
        Context ctx = getContext();
        int resId = ctx.getResources().getIdentifier("default_web_client_id", "string", ctx.getPackageName());
        if (resId != 0) {
            String fromRes = ctx.getString(resId);
            if (fromRes != null && !fromRes.trim().isEmpty()) {
                return fromRes.trim();
            }
        }
        return "";
    }

    @PluginMethod
    public void hasBuiltInWebClientId(PluginCall call) {
        Context ctx = getContext();
        int resId = ctx.getResources().getIdentifier("default_web_client_id", "string", ctx.getPackageName());
        String fromRes = resId != 0 ? ctx.getString(resId) : "";
        JSObject ret = new JSObject();
        ret.put("configured", fromRes != null && !fromRes.trim().isEmpty());
        call.resolve(ret);
    }

    @PluginMethod
    public void openExternalBrowser(PluginCall call) {
        String url = call.getString("url", "");
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://"))) {
            call.reject("INVALID_URL");
            return;
        }
        Activity activity = getActivity();
        Context ctx = activity != null ? activity : getContext();
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        if (activity == null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            ctx.startActivity(intent);
            call.resolve();
        } catch (ActivityNotFoundException e) {
            call.reject("NO_BROWSER_APP: " + e.getMessage());
        } catch (Exception e) {
            call.reject("OPEN_BROWSER_FAILED: " + e.getMessage());
        }
    }

    @PluginMethod
    public void consumePendingBrowserAuth(PluginCall call) {
        SharedPreferences prefs = getContext().getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String idToken = prefs.getString(KEY_PENDING_ID_TOKEN, "");
        String accessToken = prefs.getString(KEY_PENDING_ACCESS_TOKEN, "");
        String error = prefs.getString(KEY_PENDING_ERROR, "");

        boolean hasPending = (idToken != null && !idToken.isEmpty())
            || (accessToken != null && !accessToken.isEmpty())
            || (error != null && !error.isEmpty());

        if (hasPending) {
            prefs.edit()
                .remove(KEY_PENDING_ID_TOKEN)
                .remove(KEY_PENDING_ACCESS_TOKEN)
                .remove(KEY_PENDING_ERROR)
                .apply();
        }

        JSObject ret = new JSObject();
        ret.put("hasPending", hasPending);
        ret.put("idToken", idToken != null ? idToken : "");
        ret.put("accessToken", accessToken != null ? accessToken : "");
        ret.put("error", error != null ? error : "");
        call.resolve(ret);
    }

    @PluginMethod
    public void signIn(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("Activity unavailable for Google Sign-In");
            return;
        }

        String webClientId = resolveWebClientId(call);
        if (webClientId.isEmpty()) {
            call.reject("MISSING_WEB_CLIENT_ID");
            return;
        }

        CredentialManager credentialManager = CredentialManager.create(activity);
        GetSignInWithGoogleOption googleOption = new GetSignInWithGoogleOption.Builder(webClientId)
            .build();

        GetCredentialRequest request = new GetCredentialRequest.Builder()
            .addCredentialOption(googleOption)
            .build();

        credentialManager.getCredentialAsync(
            activity,
            request,
            new CancellationSignal(),
            executor,
            new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                @Override
                public void onResult(GetCredentialResponse result) {
                    Credential credential = result.getCredential();
                    if (credential instanceof CustomCredential
                        && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
                        try {
                            GoogleIdTokenCredential googleCred =
                                GoogleIdTokenCredential.createFrom(credential.getData());
                            JSObject ret = new JSObject();
                            ret.put("idToken", googleCred.getIdToken());
                            ret.put("email", googleCred.getId());
                            ret.put("displayName", googleCred.getDisplayName() != null ? googleCred.getDisplayName() : "");
                            activity.runOnUiThread(() -> call.resolve(ret));
                        } catch (Exception e) {
                            activity.runOnUiThread(() -> call.reject("INVALID_ID_TOKEN: " + e.getMessage()));
                        }
                    } else {
                        activity.runOnUiThread(() -> call.reject("UNEXPECTED_CREDENTIAL_TYPE"));
                    }
                }

                @Override
                public void onError(@NonNull GetCredentialException e) {
                    String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    if (e instanceof GetCredentialCancellationException) {
                        activity.runOnUiThread(() -> call.reject("SIGN_IN_CANCELLED"));
                    } else if (e instanceof NoCredentialException) {
                        activity.runOnUiThread(() -> call.reject("NO_CREDENTIAL: " + msg));
                    } else {
                        activity.runOnUiThread(() -> call.reject("CREDENTIAL_ERROR: " + msg));
                    }
                }
            }
        );
    }

    @PluginMethod
    public void signOut(PluginCall call) {
        Context ctx = getContext();
        SharedPreferences prefs = ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().clear().apply();

        CredentialManager credentialManager = CredentialManager.create(ctx);
        credentialManager.clearCredentialStateAsync(
            new ClearCredentialStateRequest(),
            new CancellationSignal(),
            executor,
            new CredentialManagerCallback<Void, ClearCredentialException>() {
                @Override
                public void onResult(Void unused) {
                    call.resolve();
                }

                @Override
                public void onError(@NonNull ClearCredentialException e) {
                    call.resolve();
                }
            }
        );
    }
}

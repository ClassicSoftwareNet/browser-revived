package com.android.browser.cloud;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.net.Uri;
import android.text.InputType;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.android.browser.BackgroundHandler;
import com.android.browser.BrowserSettings;
import com.android.browser.R;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.List;

/**
 * HTTPS-only, non-incognito password save & autofill helper.
 * Supports both classic HTML <form> submits and modern React/SPA logins (like Roblox)
 * by tracking typed credentials in memory and prompting on form submit, button click,
 * Enter key, or post-login navigation.
 *
 * The JS bridge (__brPass) is strictly one-way (page -> native);
 * saved credentials are NEVER returned to page JS unless the user explicitly taps Autofill.
 */
public final class PasswordAutofillHelper {
    private static String buildInjectJs(String token) {
        return "(function(){"
                + "try{"
                + "var tok=" + JSONObject.quote(token) + ";"
                + "var onInit=function(ev){"
                + "if(ev.data!==tok||!ev.ports||!ev.ports[0])return;"
                + "window.removeEventListener('message',onInit);"
                + "var port=ev.ports[0];"
                + "var autofillPrompted=false;"
                + "var draftTimer=null;"
                + "function sendMsg(obj){try{port.postMessage(JSON.stringify(obj));}catch(e){}}"
                + "function findUserInput(pw){"
                + "  var root=pw.form||document;"
                + "  var inputs=root.querySelectorAll('input');"
                + "  var best=null;"
                + "  for(var i=0;i<inputs.length;i++){"
                + "    var el=inputs[i];"
                + "    if(el===pw)break;"
                + "    var t=(el.type||'text').toLowerCase();"
                + "    if(t==='email'||t==='text'||t==='tel'||t==='username'){"
                + "      if(el.offsetParent!==null && el.value!==undefined)best=el;"
                + "    }"
                + "  }"
                + "  if(!best && root!==document){"
                + "    inputs=document.querySelectorAll('input');"
                + "    for(var j=0;j<inputs.length;j++){"
                + "      var el2=inputs[j];"
                + "      if(el2===pw)break;"
                + "      var t2=(el2.type||'text').toLowerCase();"
                + "      if((t2==='email'||t2==='text'||t2==='tel')&&el2.offsetParent!==null)best=el2;"
                + "    }"
                + "  }"
                + "  return best;"
                + "}"
                + "function activePwInput(){"
                + "  var pws=document.querySelectorAll('input[type=\"password\"]');"
                + "  for(var i=0;i<pws.length;i++){if(pws[i].value&&pws[i].value.length>0)return pws[i];}"
                + "  return null;"
                + "}"
                + "function sendDraft(){"
                + "  var pw=activePwInput();"
                + "  if(!pw)return;"
                + "  var u=findUserInput(pw);"
                + "  sendMsg({t:'d',u:u?String(u.value||''):'',p:String(pw.value)});"
                + "}"
                + "document.addEventListener('focusin',function(e){"
                + "  if(autofillPrompted)return;"
                + "  var t=e.target;"
                + "  if(!t||t.tagName!=='INPUT')return;"
                + "  var ty=(t.type||'text').toLowerCase();"
                + "  var isPw=(ty==='password');"
                + "  var isUser=false;"
                + "  if(!isPw&&(ty==='email'||ty==='text'||ty==='tel'||ty==='username')){"
                + "    var pws=document.querySelectorAll('input[type=\"password\"]');"
                + "    for(var i=0;i<pws.length;i++){if(findUserInput(pws[i])===t){isUser=true;break;}}"
                + "    if(!isUser){"
                + "      var ac=(t.getAttribute('autocomplete')||'').toLowerCase();"
                + "      var nm=(t.name||t.id||'').toLowerCase();"
                + "      if(ac==='username'||ac==='email'||ty==='email'||nm.indexOf('user')>=0||nm.indexOf('login')>=0||nm.indexOf('email')>=0){isUser=true;}"
                + "    }"
                + "  }"
                + "  if(isPw||isUser){"
                + "    autofillPrompted=true;"
                + "    sendMsg({t:'f'});"
                + "  }"
                + "},true);"
                + "document.addEventListener('input',function(e){"
                + "  var t=e.target;"
                + "  if(!t||t.tagName!=='INPUT')return;"
                + "  if(draftTimer)clearTimeout(draftTimer);"
                + "  draftTimer=setTimeout(sendDraft,250);"
                + "},true);"
                + "document.addEventListener('change',function(e){"
                + "  var t=e.target;"
                + "  if(t&&t.tagName==='INPUT')sendDraft();"
                + "},true);"
                + "document.addEventListener('keydown',function(e){"
                + "  if(e.key==='Enter'){"
                + "    var pw=activePwInput();"
                + "    if(pw){"
                + "      var u=findUserInput(pw);"
                + "      sendMsg({t:'s',u:u?String(u.value||''):'',p:String(pw.value)});"
                + "    }"
                + "  }"
                + "},true);"
                + "document.addEventListener('submit',function(e){"
                + "  var form=e.target;"
                + "  var pw=(form&&form.querySelector)?form.querySelector('input[type=\"password\"]'):activePwInput();"
                + "  if(!pw||!pw.value)return;"
                + "  var u=findUserInput(pw);"
                + "  sendMsg({t:'s',u:u?String(u.value||''):'',p:String(pw.value)});"
                + "},true);"
                + "document.addEventListener('click',function(e){"
                + "  var el=e.target;"
                + "  var isBtn=false;"
                + "  while(el&&el!==document.documentElement){"
                + "    var tag=el.tagName;"
                + "    if(tag==='BUTTON'||(tag==='INPUT'&&(el.type==='submit'||el.type==='button'))||el.getAttribute('role')==='button'){isBtn=true;break;}"
                + "    el=el.parentElement;"
                + "  }"
                + "  if(!isBtn)return;"
                + "  var pw=activePwInput();"
                + "  if(!pw)return;"
                + "  var u=findUserInput(pw);"
                + "  var uVal=u?String(u.value||''):'';"
                + "  var pVal=String(pw.value);"
                + "  sendMsg({t:'d',u:uVal,p:pVal});"
                + "  setTimeout(function(){sendMsg({t:'s',u:uVal,p:pVal});},500);"
                + "},true);"
                + "};"
                + "window.addEventListener('message',onInit);"
                + "}catch(err){}"
                + "})();";
    }

    private PasswordAutofillHelper() {}

    public static void injectIfEligible(Context context, final WebView view, String url, final Bridge bridge) {
        if (context == null || view == null || url == null || bridge == null) return;
        if (!BrowserSettings.getInstance().rememberPasswords()) return;
        final String origin = PasswordVaultStore.normalizeOrigin(url);
        if (origin == null) return; // HTTPS only

        // If user typed credentials on a previous URL of this site (e.g. Roblox signup/login)
        // and the SPA/site just navigated to a new page (e.g. /home), prompt to save now!
        bridge.maybePromptPendingDraftOnNavigation(origin, url);

        final String token = "pw_" + java.util.UUID.randomUUID().toString();
        view.evaluateJavascript(buildInjectJs(token), value -> bridge.attachPort(view, origin, token));
    }

    public static final class Bridge {
        private final WeakReference<Context> mCtxRef;
        private final WeakReference<WebView> mWebViewRef;
        private WebMessagePort mPort;

        // In-memory only draft for SPA logins (never persisted until user taps Save)
        private String mDraftOrigin;
        private String mDraftUrl;
        private String mDraftUser;
        private String mDraftPass;
        private String mLastPromptedKey;

        public Bridge(Context context, WebView webView) {
            mCtxRef = new WeakReference<>(context);
            mWebViewRef = new WeakReference<>(webView);
        }

        public void closePort() {
            if (mPort != null) {
                try { mPort.close(); } catch (Throwable ignored) {}
                mPort = null;
            }
        }

        void attachPort(WebView view, String origin, String token) {
            if (view == null) return;
            closePort();
            try {
                WebMessagePort[] ch = view.createWebMessageChannel();
                if (ch == null || ch.length != 2) return;
                mPort = ch[0];
                mPort.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
                    @Override
                    public void onMessage(WebMessagePort port, WebMessage message) {
                        if (message == null || message.getData() == null) return;
                        try {
                            JSONObject obj = new JSONObject(message.getData());
                            String t = obj.optString("t", "");
                            if ("f".equals(t)) {
                                onPasswordFocused();
                            } else if ("d".equals(t)) {
                                onCredentialsDraft(obj.optString("u", ""), obj.optString("p", ""));
                            } else if ("s".equals(t)) {
                                onCredentialsSubmitted(obj.optString("u", ""), obj.optString("p", ""));
                            }
                        } catch (Throwable ignored) {}
                    }
                });
                view.postWebMessage(new WebMessage(token, new WebMessagePort[]{ ch[1] }), Uri.parse(origin));
            } catch (Throwable ignored) {}
        }

        public void onPasswordFocused() {
            final Context ctx = mCtxRef.get();
            final WebView wv = mWebViewRef.get();
            if (!(ctx instanceof Activity) || wv == null) return;
            if (!BrowserSettings.getInstance().rememberPasswords()) return;

            final Activity act = (Activity) ctx;
            act.runOnUiThread(() -> {
                if (act.isFinishing()) return;
                String origin = PasswordVaultStore.normalizeOrigin(wv.getUrl());
                if (origin == null) return;

                PasswordVaultStore vault = PasswordVaultStore.getInstance(act);
                if (!vault.isVaultUnlocked()) return;

                final List<PasswordVaultStore.Credential> creds = vault.getCredentialsForOrigin(origin);
                if (creds.isEmpty()) return;

                String[] labels = new String[creds.size()];
                for (int i = 0; i < creds.size(); i++) {
                    String u = creds.get(i).username;
                    labels[i] = (u != null && !u.isEmpty()) ? u : origin;
                }

                final String expectedOrigin = origin;
                new AlertDialog.Builder(act)
                        .setTitle(act.getString(R.string.vault_autofill_title, origin.replace("https://", "")))
                        .setItems(labels, (d, which) -> {
                            String currentOrigin = PasswordVaultStore.normalizeOrigin(wv.getUrl());
                            if (!expectedOrigin.equals(currentOrigin)) return;
                            fillCredentialsInWebView(wv, expectedOrigin, creds.get(which));
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            });
        }

        public void onCredentialsDraft(final String username, final String password) {
            if (password == null || password.isEmpty()) return;
            final Context ctx = mCtxRef.get();
            final WebView wv = mWebViewRef.get();
            if (!(ctx instanceof Activity) || wv == null) return;
            if (!BrowserSettings.getInstance().rememberPasswords()) return;

            ((Activity) ctx).runOnUiThread(() -> {
                String url = wv.getUrl();
                String origin = PasswordVaultStore.normalizeOrigin(url);
                if (origin == null) return;
                mDraftOrigin = origin;
                mDraftUrl = url;
                mDraftUser = username != null ? username.trim() : "";
                mDraftPass = password;
            });
        }

        public void onCredentialsSubmitted(final String username, final String password) {
            if (password == null || password.isEmpty()) return;
            final Context ctx = mCtxRef.get();
            final WebView wv = mWebViewRef.get();
            if (!(ctx instanceof Activity) || wv == null) return;
            if (!BrowserSettings.getInstance().rememberPasswords()) return;

            final Activity act = (Activity) ctx;
            act.runOnUiThread(() -> {
                String origin = PasswordVaultStore.normalizeOrigin(wv.getUrl());
                if (origin == null) return;
                clearDraft();
                showSavePromptIfNew(act, origin, username != null ? username.trim() : "", password);
            });
        }

        /**
         * Called on UI thread when a page finishes loading. If the user had typed a password
         * on a previous URL of the same HTTPS origin (e.g. Roblox / -> /home), prompt to save!
         */
        public void maybePromptPendingDraftOnNavigation(String newOrigin, String newUrl) {
            if (mDraftOrigin == null || mDraftPass == null || mDraftPass.isEmpty()) return;
            if (mDraftOrigin.equals(newOrigin) && !mDraftUrl.equals(newUrl)) {
                String origin = mDraftOrigin;
                String user = mDraftUser != null ? mDraftUser : "";
                String pass = mDraftPass;
                clearDraft();
                Context ctx = mCtxRef.get();
                if (ctx instanceof Activity && !((Activity) ctx).isFinishing()) {
                    showSavePromptIfNew((Activity) ctx, origin, user, pass);
                }
            } else if (!mDraftOrigin.equals(newOrigin)) {
                // Navigated to a completely different site — discard draft for safety
                clearDraft();
            }
        }

        private void clearDraft() {
            mDraftOrigin = null;
            mDraftUrl = null;
            mDraftUser = null;
            mDraftPass = null;
        }

        private void showSavePromptIfNew(Activity act, String origin, String safeUser, String password) {
            if (act.isFinishing()) return;
            String promptKey = origin + "|" + safeUser + "|" + password.hashCode();
            if (promptKey.equals(mLastPromptedKey)) return;

            final PasswordVaultStore vault = PasswordVaultStore.getInstance(act);
            if (vault.isVaultUnlocked()) {
                for (PasswordVaultStore.Credential c : vault.getCredentialsForOrigin(origin)) {
                    if (safeUser.equals(c.username) && password.equals(c.password)) {
                        return;
                    }
                }
            }
            mLastPromptedKey = promptKey;

            String host = origin.replace("https://", "");
            String msg = safeUser.isEmpty()
                    ? act.getString(R.string.vault_save_prompt_message_no_user, host)
                    : act.getString(R.string.vault_save_prompt_message, safeUser, host);

            new AlertDialog.Builder(act)
                    .setTitle(R.string.vault_save_prompt_title)
                    .setMessage(msg)
                    .setPositiveButton(R.string.vault_save_button, (d, w) -> {
                        if (vault.isVaultUnlocked() || vault.ensureLocalUnlocked()) {
                            saveNow(act, vault, origin, safeUser, password);
                        } else {
                            promptMasterPassphraseAndSave(act, vault, origin, safeUser, password);
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }
    }

    private static void saveNow(Activity act, PasswordVaultStore vault,
            String origin, String username, String password) {
        BackgroundHandler.execute(() -> {
            boolean ok = vault.saveCredential(origin, username, password);
            act.runOnUiThread(() -> {
                if (!act.isFinishing()) {
                    Toast.makeText(act,
                            ok ? R.string.vault_saved_toast : R.string.cloud_generic_error,
                            Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    @SuppressWarnings("deprecation")
    private static void promptMasterPassphraseAndSave(Activity act, PasswordVaultStore vault,
            String origin, String username, String password) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * act.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        final EditText input = new EditText(act);
        input.setHint(R.string.vault_master_passphrase_hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSingleLine(true);
        box.addView(input);

        new AlertDialog.Builder(act)
                .setTitle(vault.hasEncryptedEntries()
                        ? R.string.vault_unlock_title
                        : R.string.vault_create_master_title)
                .setMessage(vault.hasEncryptedEntries()
                        ? R.string.vault_unlock_message
                        : R.string.vault_create_master_message)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    char[] pass = input.getText().toString().toCharArray();
                    if (pass.length < 4) {
                        Toast.makeText(act, R.string.vault_passphrase_too_short, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    final ProgressDialog pd = new ProgressDialog(act);
                    pd.setIndeterminate(true);
                    pd.setCancelable(false);
                    pd.setMessage(act.getString(R.string.cloud_progress_saving));
                    pd.show();
                    BackgroundHandler.execute(() -> {
                        boolean unlocked = vault.unlockOrInitialize(pass);
                        boolean saved = unlocked && vault.saveCredential(origin, username, password);
                        act.runOnUiThread(() -> {
                            try { if (pd.isShowing()) pd.dismiss(); } catch (Exception ignored) {}
                            if (act.isFinishing()) return;
                            if (!unlocked) {
                                Toast.makeText(act, R.string.vault_wrong_passphrase, Toast.LENGTH_LONG).show();
                            } else if (saved) {
                                Toast.makeText(act, R.string.vault_saved_toast, Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(act, R.string.cloud_generic_error, Toast.LENGTH_SHORT).show();
                            }
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void fillCredentialsInWebView(WebView wv, String expectedOrigin, PasswordVaultStore.Credential cred) {
        String quotedOrigin = JSONObject.quote(expectedOrigin != null ? expectedOrigin : "");
        String quotedUser = JSONObject.quote(cred.username != null ? cred.username : "");
        String quotedPass = JSONObject.quote(cred.password != null ? cred.password : "");
        String js = "(function(expectedOrigin,u,p){"
                + "try{"
                + "if(window.location.origin!==expectedOrigin)return;"
                + "var pw=document.activeElement;"
                + "var activeEl=document.activeElement;"
                + "if(!pw||pw.tagName!=='INPUT'||(pw.type||'').toLowerCase()!=='password'){"
                + "  pw=document.querySelector('input[type=\"password\"]');"
                + "}"
                + "function setVal(el,val){"
                + "  if(!el)return;"
                + "  var desc=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');"
                + "  if(desc&&desc.set)desc.set.call(el,val); else el.value=val;"
                + "  el.dispatchEvent(new Event('input',{bubbles:true}));"
                + "  el.dispatchEvent(new Event('change',{bubbles:true}));"
                + "}"
                + "if(!pw){"
                + "  if(activeEl&&activeEl.tagName==='INPUT'&&u)setVal(activeEl,u);"
                + "  return;"
                + "}"
                + "var root=pw.form||document;"
                + "var inputs=root.querySelectorAll('input');"
                + "var uEl=null;"
                + "for(var i=0;i<inputs.length;i++){"
                + "  var el=inputs[i];if(el===pw)break;"
                + "  var t=(el.type||'text').toLowerCase();"
                + "  if((t==='email'||t==='text'||t==='tel'||t==='username')&&el.offsetParent!==null)uEl=el;"
                + "}"
                + "if(!uEl&&activeEl&&activeEl!==pw&&activeEl.tagName==='INPUT')uEl=activeEl;"
                + "if(uEl&&u)setVal(uEl,u);"
                + "setVal(pw,p);"
                + "}catch(err){}"
                + "})(" + quotedOrigin + "," + quotedUser + "," + quotedPass + ");";
        wv.evaluateJavascript(js, null);
    }
}

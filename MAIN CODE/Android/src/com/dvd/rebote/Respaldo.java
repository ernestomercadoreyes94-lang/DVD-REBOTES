package com.dvd.rebote;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.util.Base64;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

// RESPALDO DE LOGROS en el cel: un archivo .dvdrespaldo cifrado con la contraseña que elijas.
// Es EXACTAMENTE el mismo formato que dvd_config.exe en la PC, así que un respaldo del cel se abre en la PC y al revés:
//   "DVDRESPALDO1:" + base64( sal(16) | iv(16) | datos cifrados AES-256-CBC | firma HMAC-SHA256(32) )
//   las 2 llaves (cifrar y firmar) salen de la contraseña con PBKDF2-HMAC-SHA1, 100,000 vueltas (como Rfc2898DeriveBytes).
// Para CREAR un respaldo primero se pide el PIN / patrón / contraseña del cel (lo revisa Android, la app nunca lo ve).
public class Respaldo {
    static final String MARCA = "DVDRESPALDO1:";
    static final int VUELTAS = 100000;
    static final int GUARDAR = 21, CARGAR = 22, CONFIRMAR_PIN = 23;

    // las contraseñas más usadas del mundo (y sus parientes): se adivinan en segundos (igual que en la PC)
    static final String[] COMUNES = {
        "123", "1234", "12345", "123456", "1234567", "12345678", "123456789", "1234567890", "0123456789",
        "111111", "000000", "1111", "0000", "121212", "654321", "987654321", "112233", "123123", "123321",
        "qwerty", "qwerty123", "asdfgh", "abc123", "password", "password1", "contraseña", "contrasena",
        "admin", "iloveyou", "teamo", "dvd", "dvdrebote", "rebote" };

    static boolean demasiadoComun(String c) {
        String t = (c == null ? "" : c).trim().toLowerCase(Locale.ROOT);
        for (String x : COMUNES) if (t.equals(x)) return true;
        return !t.isEmpty() && t.replace(String.valueOf(t.charAt(0)), "").isEmpty();   // aaaa, 7777777
    }

    // ================= cifrado =================

    // PBKDF2-HMAC-SHA1 hecho a mano (con la contraseña en UTF-8, igual que .NET); da 64 bytes: [0..31] cifrar, [32..63] firmar
    static byte[] pbkdf2(String contrasena, byte[] sal, int vueltas, int largo) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(contrasena.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        byte[] salida = new byte[largo];
        int hecho = 0;
        for (int bloque = 1; hecho < largo; bloque++) {
            mac.update(sal);
            mac.update(new byte[] { (byte) (bloque >>> 24), (byte) (bloque >>> 16), (byte) (bloque >>> 8), (byte) bloque });
            byte[] u = mac.doFinal(), t = u.clone();
            for (int i = 1; i < vueltas; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < t.length; j++) t[j] ^= u[j];
            }
            int n = Math.min(t.length, largo - hecho);
            System.arraycopy(t, 0, salida, hecho, n);
            hecho += n;
        }
        return salida;
    }

    static String cifrar(String json, String contrasena) throws Exception {
        SecureRandom r = new SecureRandom();
        byte[] sal = new byte[16], iv = new byte[16];
        r.nextBytes(sal); r.nextBytes(iv);
        byte[] ll = pbkdf2(contrasena, sal, VUELTAS, 64);
        Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(ll, 0, 32, "AES"), new IvParameterSpec(iv));
        byte[] cif = aes.doFinal(json.getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream datos = new ByteArrayOutputStream();
        datos.write(sal); datos.write(iv); datos.write(cif);
        Mac h = Mac.getInstance("HmacSHA256");
        h.init(new SecretKeySpec(ll, 32, 32, "HmacSHA256"));
        byte[] firma = h.doFinal(datos.toByteArray());
        datos.write(firma);
        java.util.Arrays.fill(ll, (byte) 0);
        return MARCA + Base64.encodeToString(datos.toByteArray(), Base64.NO_WRAP);
    }

    // null = contraseña equivocada o no es un respaldo válido
    static JSONObject descifrar(String texto, String contrasena) {
        try {
            texto = texto.trim();
            if (!texto.startsWith(MARCA)) return null;
            byte[] todo = Base64.decode(texto.substring(MARCA.length()), Base64.DEFAULT);
            if (todo.length < 16 + 16 + 16 + 32) return null;
            byte[] sal = java.util.Arrays.copyOfRange(todo, 0, 16);
            byte[] ll = pbkdf2(contrasena, sal, VUELTAS, 64);
            int n = todo.length - 32;
            Mac h = Mac.getInstance("HmacSHA256");
            h.init(new SecretKeySpec(ll, 32, 32, "HmacSHA256"));
            h.update(todo, 0, n);
            byte[] esperada = h.doFinal(), puesta = java.util.Arrays.copyOfRange(todo, n, todo.length);
            if (!MessageDigest.isEqual(esperada, puesta)) return null;   // comparación en tiempo constante
            Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
            aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(ll, 0, 32, "AES"), new IvParameterSpec(todo, 16, 16));
            String json = new String(aes.doFinal(todo, 32, n - 32), StandardCharsets.UTF_8);
            java.util.Arrays.fill(ll, (byte) 0);
            return new JSONObject(json);
        } catch (Exception e) { return null; }
    }

    static boolean esRespaldo(String texto) { return texto != null && texto.trim().startsWith(MARCA); }

    // ================= datos (mismos nombres que en la PC) =================

    static String fechaTexto(long ms) { return ms <= 0 ? "" : new SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(new java.util.Date(ms)); }
    static long fechaMs(String s) {
        try { return s == null || s.isEmpty() ? 0 : new SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).parse(s).getTime(); } catch (Exception e) { return 0; }
    }

    static JSONObject datosDe(Context c) throws Exception {
        Estadisticas.guardar(c);   // lo que faltaba guardar
        SharedPreferences sp = Estadisticas.p(c);
        JSONObject o = new JSONObject();
        o.put("Record", Estadisticas.record(c));
        o.put("RecordFecha", fechaTexto(sp.getLong("fecha", 0)));
        o.put("Total", sp.getLong("total", 0));
        o.put("SuperiorIzquierda", sp.getLong("supIzq", 0));
        o.put("SuperiorDerecha", sp.getLong("supDer", 0));
        o.put("InferiorIzquierda", sp.getLong("infIzq", 0));
        o.put("InferiorDerecha", sp.getLong("infDer", 0));
        o.put("SegundosRebotando", sp.getLong("ms", 0) / 1000);
        o.put("GastadoG", sp.getInt("gastadoG", 0));
        o.put("Skins", sp.getString("skins", ""));
        o.put("Especiales", sp.getString("especiales", ""));
        o.put("Fechas", sp.getString("fechas", ""));
        o.put("Codigos", Estadisticas.codigosParaRespaldo(c));   // las skins de código con sus imágenes
        return o;
    }

    static void aplicar(Context c, JSONObject o) {
        synchronized (Estadisticas.class) {
            Estadisticas.p(c).edit()
                .putInt("record", o.optInt("Record", 0))
                .putLong("fecha", fechaMs(o.optString("RecordFecha", "")))
                .putLong("total", o.optLong("Total", 0))
                .putLong("supIzq", o.optLong("SuperiorIzquierda", 0))
                .putLong("supDer", o.optLong("SuperiorDerecha", 0))
                .putLong("infIzq", o.optLong("InferiorIzquierda", 0))
                .putLong("infDer", o.optLong("InferiorDerecha", 0))
                .putLong("ms", (long) (o.optDouble("SegundosRebotando", 0) * 1000))
                .putInt("gastadoG", o.optInt("GastadoG", 0))
                .putString("skins", o.optString("Skins", ""))
                .putString("especiales", o.optString("Especiales", ""))
                .putString("fechas", o.optString("Fechas", ""))
                .commit();
            Estadisticas.pendTotal = 0; Estadisticas.pendMs = 0; Estadisticas.recordSesion = 0;
            for (int i = 0; i < 4; i++) Estadisticas.pendEsq[i] = 0;
        }
        Estadisticas.restaurarCodigos(c, o.optJSONArray("Codigos"));   // las skins de código que traía el respaldo
        WidgetDvd.actualizar(c);
    }

    static String resumen(JSONObject o, boolean en) {
        long esq = o.optLong("Total", 0), seg = (long) o.optDouble("SegundosRebotando", 0);
        String esp = o.optString("Especiales", ""), skins = o.optString("Skins", "");
        int logros = Estadisticas.ganados(esq, seg * 1000, esp);
        int g = Math.max(0, Estadisticas.puntosG(esq, seg * 1000, esp) - o.optInt("GastadoG", 0));
        int nSkins = skins.isEmpty() ? 0 : skins.split(",").length;
        String t = seg >= 3600 ? (seg / 3600) + " h " + (seg % 3600 / 60) + " min" : (seg / 60) + " min";
        return en
            ? "Corners: " + esq + "\nTime: " + t + "\nRecord: " + o.optInt("Record", 0) + "\nAchievements: " + logros + " / " + Estadisticas.TOTAL_LOGROS + "\nG: " + g + "\nSkins: " + nSkins
            : "Esquinas: " + esq + "\nTiempo: " + t + "\nRécord: " + o.optInt("Record", 0) + "\nLogros: " + logros + " / " + Estadisticas.TOTAL_LOGROS + "\nG: " + g + "\nSkins: " + nSkins;
    }

    // ================= pantalla =================

    static String contrasenaNueva;   // entre que se elige y se escoge dónde guardar
    static int intentos;

    static void menu(MainActivity a) {
        boolean en = IdiomaCel.ingles;
        new AlertDialog.Builder(a)
            .setTitle(en ? "⇄ Achievements backup" : "⇄ Respaldo de logros")
            .setMessage(en
                ? "Save your achievements in a .dvdrespaldo file locked with a password, or load one (also from the PC).\n\nTip: you can also open a .dvdrespaldo from WhatsApp, Drive or your Files app with \"Open with → DVD Rebote\"."
                : "Guarda tus logros en un archivo .dvdrespaldo con contraseña, o carga uno (también de la PC).\n\nTip: también puedes abrir un .dvdrespaldo desde WhatsApp, Drive o Archivos con \"Abrir con → DVD Rebote\".")
            .setPositiveButton(en ? "Save backup" : "Guardar respaldo", (d, w) -> pedirPin(a))
            .setNeutralButton(en ? "Load backup" : "Cargar respaldo", (d, w) -> elegirArchivo(a))
            .setNegativeButton(IdiomaCel.T("Cancelar"), null).show();
    }

    // 1) PIN / patrón / contraseña del cel (lo revisa Android: la app solo recibe "sí" o "no")
    static void pedirPin(MainActivity a) {
        boolean en = IdiomaCel.ingles;
        KeyguardManager km = (KeyguardManager) a.getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) {
            // sin bloqueo de pantalla no hay PIN que pedir
            Toast.makeText(a, en ? "Your phone has no screen lock, so no PIN is asked." : "Tu cel no tiene bloqueo de pantalla, así que no se pide PIN.", Toast.LENGTH_LONG).show();
            pedirContrasena(a, true, null);
            return;
        }
        String titulo = en ? "Confirm it's you" : "Confirma que eres tú";
        String sub = en ? "Enter your phone's PIN, pattern or password to create the backup" : "Pon el PIN, patrón o contraseña de tu cel para crear el respaldo";
        if (Build.VERSION.SDK_INT >= 30) try {
            android.hardware.biometrics.BiometricPrompt bp = new android.hardware.biometrics.BiometricPrompt.Builder(a)
                .setTitle(titulo).setSubtitle(sub)
                .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build();
            bp.authenticate(new android.os.CancellationSignal(), a.getMainExecutor(),
                new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) { pedirContrasena(a, true, null); }
                    @Override public void onAuthenticationError(int codigo, CharSequence msg) {
                        if (codigo == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                            || codigo == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_CANCELED) return;   // cancelado: no pasa nada
                        noSeConfirmo(a);
                    }
                });
            return;
        } catch (Exception e) { /* si este cel no deja usar BiometricPrompt, se usa la pantalla clásica */ }
        try {
            Intent i = km.createConfirmDeviceCredentialIntent(titulo, sub);
            if (i == null) pedirContrasena(a, true, null);
            else a.startActivityForResult(i, CONFIRMAR_PIN);
        } catch (Exception e) { error(a); }
    }

    static void error(Activity a) {
        boolean en = IdiomaCel.ingles;
        try {
            new AlertDialog.Builder(a).setMessage(en ? "Something went wrong with the backup. Nothing was changed." : "Algo falló con el respaldo. No se cambió nada.")
                .setPositiveButton("OK", null).show();
        } catch (Exception ignored) { }
    }

    static void noSeConfirmo(Activity a) {
        boolean en = IdiomaCel.ingles;
        new AlertDialog.Builder(a).setMessage(en ? "Couldn't confirm your phone's PIN. The backup wasn't created." : "No se pudo confirmar el PIN del cel. No se creó el respaldo.")
            .setPositiveButton("OK", null).show();
    }

    // 2) la contraseña del respaldo. crear: con confirmación y sin contraseñas comunes. Al cargar: listo(contraseña)
    static void pedirContrasena(MainActivity a, boolean crear, java.util.function.Consumer<String> listo) {
        boolean en = IdiomaCel.ingles;
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = a.dp(20);
        l.setPadding(p, a.dp(8), p, 0);
        TextView info = new TextView(a);
        info.setText(crear
            ? (en ? "Choose a password for this backup. You'll need it to load it (on the phone or the PC). Don't forget it!" : "Elige una contraseña para este respaldo. La vas a necesitar para cargarlo (en el cel o en la PC). ¡No la olvides!")
            : (en ? "Enter this backup's password." : "Pon la contraseña de este respaldo."));
        l.addView(info);
        EditText t1 = campo(a, en ? "Password" : "Contraseña");
        l.addView(t1);
        EditText t2 = campo(a, en ? "Repeat password" : "Repite la contraseña");
        if (crear) l.addView(t2);
        TextView error = new TextView(a);
        error.setTextColor(Color.rgb(255, 110, 110));
        if (!crear && intentos > 0) error.setText(en ? "Wrong password. Attempts left: " + (3 - intentos) : "Contraseña incorrecta. Te quedan " + (3 - intentos) + " intentos.");
        l.addView(error);
        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(crear ? (en ? "Backup password" : "Contraseña del respaldo") : (en ? "Load backup" : "Cargar respaldo"))
            .setView(l).setPositiveButton("OK", null).setNegativeButton(IdiomaCel.T("Cancelar"), null).create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String c1 = t1.getText().toString();
            if (crear && demasiadoComun(c1)) { error.setText(en ? "Too common, try another one." : "Demasiado común, prueba otra."); return; }
            if (crear && c1.length() < 4) { error.setText(en ? "Use at least 4 characters." : "Usa al menos 4 caracteres."); return; }
            if (crear && !c1.equals(t2.getText().toString())) { error.setText(en ? "The passwords don't match." : "Las contraseñas no coinciden."); return; }
            if (c1.isEmpty()) return;
            dlg.dismiss();
            if (crear) {
                contrasenaNueva = c1;
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "logros_dvd.dvdrespaldo");
                try { a.startActivityForResult(i, GUARDAR); } catch (Exception e) { contrasenaNueva = null; sinArchivos(a); }
            } else listo.accept(c1);
        }));
        dlg.show();
    }

    static EditText campo(Activity a, String pista) {
        EditText e = new EditText(a);
        e.setHint(pista);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    static void elegirArchivo(MainActivity a) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { a.startActivityForResult(i, CARGAR); } catch (Exception e) { sinArchivos(a); }
    }

    static void sinArchivos(Activity a) {
        boolean en = IdiomaCel.ingles;
        new AlertDialog.Builder(a).setMessage(en ? "Your phone has no app to choose files." : "Tu cel no tiene una app para elegir archivos.").setPositiveButton("OK", null).show();
    }

    // 3) guardar en el archivo que eligió (el cifrado tarda ~1 s: se hace fuera de la pantalla)
    static void guardarEn(MainActivity a, Uri uri) {
        boolean en = IdiomaCel.ingles;
        String c = contrasenaNueva;
        contrasenaNueva = null;
        if (c == null) return;
        Toast.makeText(a, en ? "Encrypting…" : "Cifrando…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean ok;
            try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                out.write(cifrar(datosDe(a).toString(), c).getBytes(StandardCharsets.UTF_8));
                ok = true;
            } catch (Throwable e) { ok = false; }
            boolean fin = ok;
            a.runOnUiThread(() -> { if (!a.isFinishing() && !a.isDestroyed()) new AlertDialog.Builder(a)
                .setMessage(fin
                    ? (en ? "✓ Backup saved and encrypted.\n\nTo load it on another phone or on the PC you'll need its password." : "✓ Respaldo guardado y cifrado.\n\nPara cargarlo en otro cel o en la PC vas a necesitar su contraseña.")
                    : (en ? "Couldn't save the backup." : "No se pudo guardar el respaldo."))
                .setPositiveButton("OK", null).show(); });
        }).start();
    }

    // abrir un respaldo (del botón o de "Abrir con")
    static void cargarDe(MainActivity a, Uri uri) {
        boolean en = IdiomaCel.ingles;
        String texto;
        try (InputStream in = a.getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n, total = 0;
            while ((n = in.read(buf)) > 0 && (total += n) < 30_000_000) b.write(buf, 0, n);
            texto = b.toString("UTF-8");
        } catch (Exception e) { texto = null; }
        if (!esRespaldo(texto)) {
            new AlertDialog.Builder(a).setMessage(en ? "That file isn't a DVD Rebote backup." : "Ese archivo no es un respaldo de DVD Rebote.").setPositiveButton("OK", null).show();
            return;
        }
        intentos = 0;
        probar(a, texto);
    }

    static void probar(MainActivity a, String texto) {
        boolean en = IdiomaCel.ingles;
        pedirContrasena(a, false, c -> {
            Toast.makeText(a, en ? "Checking…" : "Revisando…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                JSONObject o = descifrar(texto, c);
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (o != null) { comparar(a, o); return; }
                    intentos++;
                    if (intentos >= 3) new AlertDialog.Builder(a).setMessage(en ? "Wrong password 3 times. Nothing was loaded." : "Contraseña incorrecta 3 veces. No se cargó nada.").setPositiveButton("OK", null).show();
                    else probar(a, texto);
                });
            }).start();
        });
    }

    // 4) antes de reemplazar: lo de ahora contra lo del respaldo
    static void comparar(MainActivity a, JSONObject o) {
        boolean en = IdiomaCel.ingles;
        String ahora;
        try { ahora = resumen(datosDe(a), en); } catch (Exception e) { ahora = "-"; }
        new AlertDialog.Builder(a)
            .setTitle(en ? "Replace your achievements?" : "¿Reemplazar tus logros?")
            .setMessage((en ? "NOW:\n" : "AHORA:\n") + ahora + "\n\n" + (en ? "BACKUP:\n" : "RESPALDO:\n") + resumen(o, en))
            .setPositiveButton(en ? "Replace" : "Reemplazar", (d, w) -> {
                boolean corria = DvdService.corriendo;
                if (corria) a.stopService(new Intent(a, DvdService.class));
                a.handler.postDelayed(() -> {
                    aplicar(a, o);
                    if (corria) a.abrir();
                    a.refreshEstado();
                    Toast.makeText(a, en ? "✓ Backup loaded" : "✓ Respaldo cargado", Toast.LENGTH_LONG).show();
                }, corria ? 600 : 0);
            })
            .setNegativeButton(IdiomaCel.T("Cancelar"), null).show();
    }
}

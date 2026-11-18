package com.dvd.rebote;

import android.content.Context;
import android.content.SharedPreferences;

// Estadísticas guardadas (no se borran al cerrar): récord, esquinas en total, cuál toca más y tiempo rebotando.
// Con trucos que ayudan a tocar esquinas (LANZAR, SOLO, TURBO...) no cuentan: ver Cheats.trucoActivo().
// Se juntan en memoria y se guardan cada 10 segundos (con muchos DVDs hay muchas esquinas por segundo).
public class Estadisticas {
    static final String PREFS = "record";   // el récord ya se guardaba aquí
    static final String[] CLAVES = { "supIzq", "supDer", "infIzq", "infDer" };
    static final String[] NOMBRES = { "Arriba izquierda", "Arriba derecha", "Abajo izquierda", "Abajo derecha" };

    static long pendTotal, pendMs, ultimoGuardado;
    static final long[] pendEsq = new long[4];
    static int recordSesion;                // esquinas sin trucos de esta vez (para el récord)

    static SharedPreferences p(Context c) { if (appCtx == null) appCtx = c.getApplicationContext(); return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ---- logros: 50 / 100 / 500 / 1000 esquinas y 1 / 2 / 5 horas rebotando (en total, sin trucos) ----
    static final long[] LOGROS_ESQUINAS = { 50, 100, 500, 1000, 2500, 5000, 10000 };
    static final int[] LOGROS_HORAS = { 1, 2, 5, 10, 24 };

    // nombres y puntos (mismo orden que arriba; igual que en la PC)
    static final String[] NOMBRES_ESQUINAS = {
        "10G: Primeras 50 esquinas", "20G: Cazador de esquinas (100)",
        "50G: Maestro de las esquinas (500)", "100G: Leyenda del DVD (1000)",
        "200G: Esquinero profesional (2500)", "300G: El DVD ya te conoce (5000)",
        "400G: Esquinero leyenda (10000)" };
    static final String[] NOMBRES_HORAS = {
        "20G: Una hora mirando el DVD", "40G: ¿No tienes nada que hacer? (2 h)",
        "100G: Tener mucho tiempo libre (5 h)", "150G: Esto ya es un trabajo (10 h)",
        "500G: Un día entero rebotando (24 h)" };
    // ---- LOGROS ESPECIALES (pasan una vez y se guardan; igual que en la PC) ----
    static final String[] ESPECIALES_ID = { "doble", "racha" };
    static final String[] NOMBRES_ESPECIALES = { "150G: Esquina doble", "100G: Racha de esquinas" };
    static final String[] DESC_ESPECIALES = { "Dos DVDs tocan esquina casi al mismo tiempo", "Toca 3 esquinas en menos de 1 minuto" };
    static final String[] DESC_ESPECIALES_EN = { "Two DVDs hit a corner almost at the same time", "Hit 3 corners in under 1 minute" };
    static final int TOTAL_LOGROS = 7 + 5 + 2;   // 14

    // ---- TROFEOS: bronce (1 logro), plata (4), oro (7) y diamante (todos: 14) ----
    static final String[] NOMBRES_TROFEOS = { "Pequeños pasos", "¿Cuánto tiempo tienes?", "¿En serio llegamos aquí?", "Bro consigue un trabajo" };
    static final String[] METALES = { "bronce", "plata", "oro", "diamante" };
    static final String[] CONDICION_TROFEOS = { "Consigue un logro", "Consigue 4 logros", "Consigue 7 logros", "Consigue todos los logros (14)" };
    static final int[] LOGROS_PARA_TROFEO = { 1, 4, 7, 14 };
    // ---- LOGRO SECRETO y PLATINO (código ALIEN; igual que en la PC): no se ven hasta que pones el código ----
    // El secreto NO cuenta para los 14 ni da G. PLATINO = los 14 logros + el secreto, y regala la skin Alien.
    static final String ALIEN_ID = "alien";
    static final String NOMBRE_ALIEN = "Obsesionado con los aliens XD";
    static final String NOMBRE_PLATINO = "Alien";
    static final int VERDE_ALIEN = android.graphics.Color.rgb(110, 235, 90);
    // 2.º SECRETO (código NOESCAPE404, que da la página del QR de NO ESCAPE): "¿Eso es todo?" y la skin roja NO ESCAPE
    static final String NOESCAPE_ID = "noescape", CODIGO_NOESCAPE = "NOESCAPE404", NOMBRE_NOESCAPE = "¿Eso es todo?";
    static final int ROJO_NOESCAPE = android.graphics.Color.rgb(255, 45, 45);
    static boolean tieneNoEscape(Context c) { return tieneEspecial(especiales(c), NOESCAPE_ID); }
    static boolean tienePlatino(long esq, long ms, String esp) { return tieneEspecial(esp, ALIEN_ID) && ganados(esq, ms, esp) >= TOTAL_LOGROS; }
    static boolean tieneAlien(Context c) { return tieneEspecial(especiales(c), ALIEN_ID); }
    static boolean platino(Context c) { return tienePlatino(totalEsquinas(c), totalMs(c), especiales(c)); }

    // código ALIEN: guarda el logro secreto. Devuelve 0 si ya lo tenías, 1 = nuevo, 2 = nuevo y con PLATINO
    static synchronized int ganarAlien(Context c) { return ganarSecreto(c, ALIEN_ID); }
    // cualquier logro secreto (ALIEN o NO ESCAPE): 0 = ya lo tenías, 1 = nuevo, 2 = nuevo y con PLATINO (solo el ALIEN)
    static synchronized int ganarSecreto(Context c, String id) {
        String esp = especiales(c);
        if (tieneEspecial(esp, id)) return 0;
        esp = esp.isEmpty() ? id : esp + "," + id;
        p(c).edit().putString("especiales", esp).commit();
        anotarFecha(c, id);
        return ALIEN_ID.equals(id) && tienePlatino(totalEsquinas(c), totalMs(c), esp) ? 2 : 1;
    }
    // el aviso del logro secreto (lo dibuja DvdView en verde con la cara del alien)
    static void logroSecreto() { logroSecreto(ALIEN_ID); }
    static void logroSecreto(String id) {
        Cheats.logroTrofeo = 0;
        Cheats.logroSecreto = true;
        Cheats.secretoId = id;
        Cheats.logroTexto = NOESCAPE_ID.equals(id) ? NOMBRE_NOESCAPE : NOMBRE_ALIEN;
        Cheats.logroNanos = System.nanoTime();
    }

    // ---- TIENDA: skins para el logo, se compran con los G de los logros (igual que en la PC) ----
    static final String[] SKINS_ID = { "bronce", "plata", "oro", "diamante", "neon", "fuego", "arcoiris", "holograma" };
    static final int[] SKINS_PRECIO = { 100, 200, 350, 800, 120, 160, 200, 210 };   // con todos los logros (2140 G) alcanza para todas

    static int puntosDe(String puntosYNombre) {
        try { return Integer.parseInt(puntosYNombre.substring(0, puntosYNombre.indexOf('G'))); } catch (Exception e) { return 0; }
    }
    // ---- HISTORIAL DE LOGROS (igual que la PC): "esq0=29/11/2026 14:30;hor2=...;doble=..." en las preferencias ----
    static String fechas(Context c) { return p(c).getString("fechas", ""); }
    static String fechaDe(String fechas, String id) {
        if (fechas == null || fechas.isEmpty()) return "";
        for (String x : fechas.split(";")) { int i = x.indexOf('='); if (i > 0 && x.substring(0, i).equals(id)) return x.substring(i + 1); }
        return "";
    }
    static synchronized void anotarFecha(Context c, String id) {
        String f = fechas(c);
        if (!fechaDe(f, id).isEmpty()) return;   // la primera vez es la que cuenta
        String nueva = id + "=" + new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.ROOT).format(new java.util.Date());
        p(c).edit().putString("fechas", f.isEmpty() ? nueva : f + ";" + nueva).apply();
    }
    static boolean tieneEspecial(String esp, String id) { return esp != null && !esp.isEmpty() && ("," + esp + ",").contains("," + id + ","); }
    static String especiales(Context c) { return p(c).getString("especiales", ""); }
    static int puntosG(long esquinas, long ms, String esp) {
        int g = 0;
        for (int i = 0; i < LOGROS_ESQUINAS.length; i++) if (esquinas >= LOGROS_ESQUINAS[i]) g += puntosDe(NOMBRES_ESQUINAS[i]);
        for (int i = 0; i < LOGROS_HORAS.length; i++) if (ms >= LOGROS_HORAS[i] * 3600_000L) g += puntosDe(NOMBRES_HORAS[i]);
        for (int i = 0; i < ESPECIALES_ID.length; i++) if (tieneEspecial(esp, ESPECIALES_ID[i])) g += puntosDe(NOMBRES_ESPECIALES[i]);
        return g;
    }
    static int saldoG(Context c) { return Math.max(0, puntosG(totalEsquinas(c), totalMs(c), especiales(c)) - p(c).getInt("gastadoG", 0)); }

    // gana un logro especial (k: 0 doble, 1 racha); sale el aviso y, si toca, el trofeo
    static synchronized void ganarEspecial(Context c, int k) {
        String esp = especiales(c), id = ESPECIALES_ID[k];
        if (tieneEspecial(esp, id)) return;
        long esq = totalEsquinas(c), ms = totalMs(c);
        int antes = ganados(esq, ms, esp);
        esp = esp.isEmpty() ? id : esp + "," + id;
        p(c).edit().putString("especiales", esp).apply();
        anotarFecha(c, id);
        logro(NOMBRES_ESPECIALES[k]);
        revisarTrofeos(antes, ganados(esq, ms, esp));
    }
    // ---- CÓDIGOS DE LA TIENDA (igual que la PC): se crean en la página y se canjean aquí ----
    //  dan una skin (la foto del DVD) y un logro; se guardan como logro especial "cod:GTA6" (con fecha)
    static final String SERVIDOR = "https://dvd-rebote.pages.dev";
    static final int ORO_CODIGO = android.graphics.Color.rgb(255, 205, 60);
    static String limpiarCodigo(String c) {
        StringBuilder b = new StringBuilder();
        for (char ch : (c == null ? "" : c).toUpperCase(java.util.Locale.ROOT).toCharArray()) if ((ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')) b.append(ch);
        return b.length() > 24 ? b.substring(0, 24) : b.toString();
    }
    static boolean esCodigo(String s) { return s != null && s.startsWith("cod:"); }
    static String codigoDe(String s) { return esCodigo(s) ? limpiarCodigo(s.substring(4)) : ""; }
    static java.io.File carpetaCodigos(Context c) { java.io.File f = new java.io.File(c.getFilesDir(), "codigos"); f.mkdirs(); return f; }
    static java.io.File skinCodigo(Context c, String cod) { return new java.io.File(carpetaCodigos(c), limpiarCodigo(cod) + "_skin.png"); }
    static java.io.File logroCodigo(Context c, String cod) { return new java.io.File(carpetaCodigos(c), limpiarCodigo(cod) + "_logro.png"); }
    // el sonido de la skin (mp3 o wav), o null si no tiene
    static java.io.File sonidoCodigo(Context c, String cod) {
        for (String ext : new String[] { ".mp3", ".wav" }) { java.io.File f = new java.io.File(carpetaCodigos(c), limpiarCodigo(cod) + "_sonido" + ext); if (f.exists()) return f; }
        return null;
    }
    // baja la skin, el logro y el sonido de un código y guarda su info (al canjear y al actualizar)
    static void guardarDatos(Context c, org.json.JSONObject d, String cod) throws Exception {
        guardarImagen(bajar(SERVIDOR + d.getString("imgSkin")), skinCodigo(c, cod));
        String lg = d.optString("imgLogro", "");
        guardarImagen(bajar(SERVIDOR + (lg.isEmpty() ? d.getString("imgSkin") : lg)), logroCodigo(c, cod));
        java.io.File viejo = sonidoCodigo(c, cod);
        if (viejo != null) viejo.delete();
        String son = d.optString("sonido", "");
        if (!son.isEmpty()) {
            byte[] datos = bajar(SERVIDOR + son);
            boolean wav = datos.length > 4 && datos[0] == 'R' && datos[1] == 'I' && datos[2] == 'F' && datos[3] == 'F';
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(carpetaCodigos(c), cod + "_sonido" + (wav ? ".wav" : ".mp3")))) { o.write(datos); }
        }
        p(c).edit().putString("codinfo_" + cod, d.optString("skinNombre", cod) + "\n" + d.optString("logroNombre", cod) + "\n" + d.optString("logroDesc", "")
            + "\n" + d.optString("efecto", "chispas") + "\n" + d.optString("rebote", "normal") + "\n" + d.optString("color", "#ffcd3c") + "\n" + d.optLong("version", 0)).commit();
        infoCodigo(c, cod);
    }
    // [0] nombre de la skin, [1] nombre del logro, [2] descripción
    // [0] skin, [1] logro, [2] descripción, [3] efecto, [4] rebote, [5] color (#rrggbb). Se guarda en memoria para los efectos.
    static final java.util.HashMap<String, String[]> infoGuardada = new java.util.HashMap<>();
    static String[] infoCodigo(Context c, String cod) {
        cod = limpiarCodigo(cod);
        String[] r = p(c).getString("codinfo_" + cod, cod + "\n" + cod + "\n").split("\n", -1);
        String[] def = { cod, cod, "", "chispas", "normal", "#ffcd3c", "" };   // [6] = versión (para actualizarse si lo cambian)
        for (int i = 0; i < def.length && i < r.length; i++) if (!r[i].trim().isEmpty()) def[i] = r[i].trim();
        synchronized (infoGuardada) { infoGuardada.put(cod, def); }
        return def;
    }
    // para los efectos (sin Context): lo último que se leyó de ese código
    static String[] infoGuardada(String cod) {
        synchronized (infoGuardada) { String[] r = infoGuardada.get(limpiarCodigo(cod)); if (r != null) return r; }
        return new String[] { cod, cod, "", "chispas", "normal", "#ffcd3c" };
    }
    static int colorCodigo(String cod) {
        try { return android.graphics.Color.parseColor(infoGuardada(cod)[5]); } catch (Exception e) { return ORO_CODIGO; }
    }

    // ---- RESPALDO: las skins de código viajan dentro del respaldo (con sus imágenes) ----
    static org.json.JSONArray codigosParaRespaldo(Context c) {
        org.json.JSONArray r = new org.json.JSONArray();
        for (String id : codigosQueTengo(c)) {
            String cod = codigoDe(id);
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("codigo", cod);
                org.json.JSONArray info = new org.json.JSONArray();
                for (String x : infoCodigo(c, cod)) info.put(x);
                o.put("info", info);
                o.put("skin", android.util.Base64.encodeToString(leer(skinCodigo(c, cod)), android.util.Base64.NO_WRAP));
                o.put("logro", logroCodigo(c, cod).exists() ? android.util.Base64.encodeToString(leer(logroCodigo(c, cod)), android.util.Base64.NO_WRAP) : "");
                java.io.File son = sonidoCodigo(c, cod);
                o.put("sonido", son != null ? android.util.Base64.encodeToString(leer(son), android.util.Base64.NO_WRAP) : "");
                o.put("sonidoExt", son != null && son.getName().endsWith(".wav") ? ".wav" : ".mp3");
                r.put(o);
            } catch (Exception ignored) { }
        }
        return r;
    }
    static byte[] leer(java.io.File f) throws Exception {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[16384]; int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toByteArray();
        }
    }
    static void restaurarCodigos(Context c, org.json.JSONArray l) {
        if (l == null) return;
        for (int i = 0; i < l.length(); i++) {
            try {
                org.json.JSONObject o = l.getJSONObject(i);
                String cod = limpiarCodigo(o.optString("codigo", ""));
                if (cod.length() < 3) continue;
                guardarImagen(android.util.Base64.decode(o.getString("skin"), android.util.Base64.DEFAULT), skinCodigo(c, cod));
                String lg = o.optString("logro", "");
                guardarImagen(android.util.Base64.decode(lg.isEmpty() ? o.getString("skin") : lg, android.util.Base64.DEFAULT), logroCodigo(c, cod));
                String son = o.optString("sonido", "");
                if (!son.isEmpty()) try (java.io.FileOutputStream fo = new java.io.FileOutputStream(new java.io.File(carpetaCodigos(c), cod + "_sonido" + (".wav".equals(o.optString("sonidoExt")) ? ".wav" : ".mp3")))) {
                    fo.write(android.util.Base64.decode(son, android.util.Base64.DEFAULT));
                }
                org.json.JSONArray info = o.optJSONArray("info");
                StringBuilder sb = new StringBuilder();
                if (info != null) for (int k = 0; k < info.length(); k++) { if (k > 0) sb.append("\n"); sb.append(info.optString(k, "")); }
                p(c).edit().putString("codinfo_" + cod, sb.toString()).commit();
                infoCodigo(c, cod);
            } catch (Exception ignored) { }
        }
    }
    static java.util.List<String> codigosQueTengo(Context c) {
        java.util.List<String> r = new java.util.ArrayList<>();
        for (String e : especiales(c).split(",")) if (esCodigo(e) && skinCodigo(c, codigoDe(e)).exists()) r.add("cod:" + codigoDe(e));
        return r;
    }
    // avisa al servidor que alguien puso un código secreto (sale en "Canjes en vivo" y en Estadísticas del panel).
    // En segundo plano: si no hay internet no pasa nada.
    static void avisarSecreto(String codigo) {
        new Thread(() -> {
            try {
                java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(SERVIDOR + "/api/secreto/" + codigo).openConnection();
                h.setConnectTimeout(10000); h.setReadTimeout(15000);
                h.setRequestMethod("POST"); h.setDoOutput(true);
                h.setRequestProperty("User-Agent", "DVD-Rebote-Tienda/Android");
                h.getOutputStream().close();
                h.getResponseCode(); h.disconnect();
            } catch (Exception ignored) { }
        }).start();
    }
    // EVENTO que root prendió en el panel (navidad, halloween, anionuevo; "" si no hay). Un hilo lo pregunta cada 5 minutos;
    // sin internet se queda el último que se supo.
    static volatile String evento = "";
    static Thread hiloEvento;
    static synchronized void empezarEvento() {
        if (hiloEvento != null) return;
        hiloEvento = new Thread(() -> {
            while (true) {
                try {
                    org.json.JSONObject d = new org.json.JSONObject(new String(bajar(SERVIDOR + "/api/evento"), java.nio.charset.StandardCharsets.UTF_8));
                    String e = d.isNull("evento") ? "" : d.optString("evento", "");
                    evento = "navidad".equals(e) || "halloween".equals(e) || "anionuevo".equals(e) ? e : "";
                } catch (Exception ignored) { }
                try { Thread.sleep(5 * 60 * 1000); } catch (InterruptedException x) { return; }
            }
        }, "evento");
        hiloEvento.setDaemon(true);
        hiloEvento.start();
    }

    static byte[] bajar(String url) throws Exception {
        java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        h.setConnectTimeout(10000); h.setReadTimeout(15000);
        h.setRequestProperty("User-Agent", "DVD-Rebote-Tienda/Android");   // el panel dice "en cel" en Canjes en vivo
        int st = h.getResponseCode();
        if (st == 404) throw new java.io.FileNotFoundException();
        if (st == 410) {   // venció o se acabaron los canjes: el servidor dice cuál
            String msg = "Ese código ya no está disponible.";
            try (java.io.InputStream e = h.getErrorStream()) {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
                while (e != null && (n = e.read(b)) > 0) o.write(b, 0, n);
                msg = new org.json.JSONObject(new String(o.toByteArray(), java.nio.charset.StandardCharsets.UTF_8)).optString("error", msg);
            } catch (Exception ignored) { }
            throw new IllegalStateException(msg);
        }
        if (st != 200) throw new java.io.IOException("HTTP " + st);
        try (java.io.InputStream in = h.getInputStream()) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n, total = 0;
            while ((n = in.read(buf)) > 0) { o.write(buf, 0, n); if ((total += n) > 6_000_000) throw new java.io.IOException("muy grande"); }
            return o.toByteArray();
        } finally { h.disconnect(); }
    }
    static void guardarImagen(byte[] datos, java.io.File f) throws Exception {
        android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeByteArray(datos, 0, datos.length);
        if (b == null) throw new java.io.IOException("no es imagen");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o); }
    }
    // canjea un código (¡fuera de la pantalla, usa internet!). null = salió bien (id[0] = "cod:GTA6"), si no, el error
    static String canjear(Context c, String texto, String[] id) {
        boolean en = IdiomaCel.ingles;
        String cod = limpiarCodigo(texto);
        id[0] = "cod:" + cod;
        if (cod.length() < 3) return en ? "Write a code." : "Escribe un código.";
        if (tieneEspecial(especiales(c), id[0]) && skinCodigo(c, cod).exists()) return en ? "You already redeemed that code." : "Ya canjeaste ese código.";
        org.json.JSONObject d;
        try { d = new org.json.JSONObject(new String(bajar(SERVIDOR + "/api/codigo/" + cod), java.nio.charset.StandardCharsets.UTF_8)); }
        catch (java.io.FileNotFoundException e) { return en ? "Wrong or disabled code." : "Código incorrecto o desactivado."; }
        catch (IllegalStateException e) { return en ? "That code expired or ran out." : e.getMessage(); }
        catch (Exception e) { return en ? "Couldn't connect. Check your internet." : "No se pudo conectar. Revisa tu internet."; }
        try { guardarDatos(c, d, cod); }
        catch (Exception e) { return en ? "Couldn't download the skin. Try again." : "No se pudo bajar la skin. Prueba otra vez."; }
        ganarSecreto(c, id[0]);   // el logro (con su fecha)
        return null;
    }
    // ---- CÓDIGOS ELIMINADOS (igual que la PC): si se borró en el panel, a quien lo canjeó se le quita la skin y su logro.
    //      Solo si el servidor contesta claro que ya no existe (sin internet o con error, no se toca nada). ¡Usa internet!
    static java.util.List<String> quitarBorrados(Context c) {
        java.util.List<String> quitados = new java.util.ArrayList<>();
        for (String id : codigosQueTengo(c)) {
            String cod = codigoDe(id);
            try {
                org.json.JSONObject d = new org.json.JSONObject(new String(bajar(SERVIDOR + "/api/existe/" + cod), java.nio.charset.StandardCharsets.UTF_8));
                if (d.has("existe") && !d.getBoolean("existe")) { quitarCodigo(c, cod); quitados.add(cod); }
                else if (d.optBoolean("existe", false)) {
                    // ¿lo cambiaron en el panel (sonido, efecto, color, imágenes)? -> se actualiza solo
                    String version = String.valueOf(d.optLong("version", 0));
                    if (!"0".equals(version) && !version.equals(infoCodigo(c, cod)[6]))
                        guardarDatos(c, new org.json.JSONObject(new String(bajar(SERVIDOR + "/api/info/" + cod), java.nio.charset.StandardCharsets.UTF_8)), cod);
                }
            } catch (Exception ignored) { }
        }
        return quitados;
    }
    static synchronized void quitarCodigo(Context c, String cod) {
        cod = limpiarCodigo(cod);
        String id = "cod:" + cod;
        StringBuilder esp = new StringBuilder();
        for (String e : especiales(c).split(",")) if (!e.isEmpty() && !e.equals(id)) { if (esp.length() > 0) esp.append(','); esp.append(e); }
        StringBuilder fe = new StringBuilder();
        for (String x : fechas(c).split(";")) { int i = x.indexOf('='); if (!x.isEmpty() && !(i > 0 && x.substring(0, i).equals(id))) { if (fe.length() > 0) fe.append(';'); fe.append(x); } }
        p(c).edit().putString("especiales", esp.toString()).putString("fechas", fe.toString()).remove("codinfo_" + cod).commit();
        SharedPreferences aj = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE);
        if (id.equals(aj.getString("skin", ""))) aj.edit().putString("skin", "").apply();   // la tenía puesta: vuelve la normal
        skinCodigo(c, cod).delete(); logroCodigo(c, cod).delete();
        java.io.File son = sonidoCodigo(c, cod); if (son != null) son.delete();
        synchronized (infoGuardada) { infoGuardada.remove(cod); }
    }

    // el aviso del logro de un código (lo dibuja DvdView en dorado con su imagen)
    static void avisoCodigo(Context c, String cod) {
        Cheats.logroTrofeo = 0;
        Cheats.logroSecreto = true;
        Cheats.secretoId = "cod:" + limpiarCodigo(cod);
        Cheats.logroTexto = infoCodigo(c, cod)[1];
        Cheats.logroNanos = System.nanoTime();
    }

    static boolean tieneSkin(Context c, String s) {
        if ("alien".equals(s)) return platino(c);
        if (esCodigo(s)) return tieneEspecial(especiales(c), s) && skinCodigo(c, codigoDe(s)).exists();   // skin de un código   // la skin Alien no se compra: es el premio del platino
        if ("noescape".equals(s)) return tieneNoEscape(c);   // la skin NO ESCAPE: el premio del código de la página NO ESCAPE
        return s != null && !s.isEmpty() && ("," + p(c).getString("skins", "") + ",").contains("," + s + ",");
    }
    static synchronized boolean comprar(Context c, String s, int precio) {
        if (tieneSkin(c, s) || saldoG(c) < precio) return false;
        String tengo = p(c).getString("skins", "");
        p(c).edit().putInt("gastadoG", p(c).getInt("gastadoG", 0) + precio)
            .putString("skins", tengo.isEmpty() ? s : tengo + "," + s).apply();
        return true;
    }
    // la skin elegida (solo si la compraste); null = colores normales
    static String skinActiva(Context c) {
        String s = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE).getString("skin", "");
        return tieneSkin(c, s) ? s : null;
    }
    static int colorSkin(String s) {
        if ("bronce".equals(s)) return android.graphics.Color.rgb(225, 140, 70);
        if ("plata".equals(s)) return android.graphics.Color.rgb(205, 215, 230);
        if ("oro".equals(s)) return android.graphics.Color.rgb(255, 205, 60);
        if ("diamante".equals(s)) return android.graphics.Color.rgb(130, 235, 255);
        if ("neon".equals(s)) return android.graphics.Color.rgb(255, 70, 210);
        if ("fuego".equals(s)) return android.graphics.Color.rgb(255, 130, 40);
        if ("arcoiris".equals(s)) return android.graphics.Color.rgb(120, 200, 255);
        if ("holograma".equals(s)) return android.graphics.Color.rgb(190, 160, 255);
        if ("alien".equals(s)) return VERDE_ALIEN;
        if ("noescape".equals(s)) return ROJO_NOESCAPE;
        return android.graphics.Color.WHITE;
    }

    // ruido fijo (siempre da lo mismo para el mismo número): metal cepillado y caras del diamante
    static double ruido(int n) {
        n = (n << 13) ^ n;
        return ((n * (n * n * 15731 + 789221) + 1376312589) & 0x7fffffff) / 2147483647.0;
    }
    // los 4 tonos de cada metal: sombra profunda, sombra, medio y luz
    static int[][] tonosSkin(String s) {
        if ("bronce".equals(s)) return new int[][] { { 58, 24, 8 }, { 132, 62, 24 }, { 208, 122, 60 }, { 255, 212, 160 } };
        if ("plata".equals(s)) return new int[][] { { 40, 45, 56 }, { 108, 116, 132 }, { 192, 200, 214 }, { 255, 255, 255 } };
        if ("oro".equals(s)) return new int[][] { { 88, 46, 0 }, { 172, 108, 8 }, { 242, 190, 48 }, { 255, 249, 196 } };
        if ("diamante".equals(s)) return new int[][] { { 8, 52, 112 }, { 36, 136, 210 }, { 150, 226, 255 }, { 248, 255, 255 } };
        return null;
    }

    // pinta el logo (lo que no es transparente) de METAL de verdad (igual que DvdConfig.Metalizar en la PC):
    // relieve en los bordes, reflejo tipo cromo, metal cepillado (o caras talladas con arcoíris en el diamante),
    // franjas de brillo y destellos en el diamante. Se hace una vez y queda guardado.
    static void metalizar(android.graphics.Bitmap b, String s) {
        int[][] tono = tonosSkin(s);
        boolean especial = esSkinEspecial(s);
        if (tono == null && !especial) return;
        boolean diamante = "diamante".equals(s);
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int[] alfa = new int[w * h];
        for (int i = 0; i < px.length; i++) alfa[i] = px[i] >>> 24;
        int rb = Math.max(1, Math.round(h * 0.035f));   // ancho del relieve
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = y * w + x, a = alfa[i];
                if (a == 0) continue;
                double fy = (double) y / Math.max(1, h - 1), fx = (double) x / Math.max(1, w - 1);
                double rel = relieve(alfa, w, h, x, y, rb);
                double[] c = especial ? tonoEspecial(s, fx, fy, x, y, rel) : tonoMetal(tono, diamante, fx, fy, x, y, rel);
                px[i] = (a << 24) | ((int) c[0] << 16) | ((int) c[1] << 8) | (int) c[2];
            }
        b.setPixels(px, 0, w, 0, 0, w, h);
        if (!diamante && !"holograma".equals(s)) return;   // destellos: diamante y holograma
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint bl = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        bl.setColor(android.graphics.Color.argb(240, 255, 255, 255));
        android.graphics.Paint halo = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        halo.setColor(android.graphics.Color.argb(70, 200, 245, 255));
        double[][] pos = { { 0.16, 0.26 }, { 0.47, 0.18 }, { 0.82, 0.32 }, { 0.3, 0.7 }, { 0.68, 0.76 }, { 0.6, 0.42 }, { 0.1, 0.6 } };
        float[] tam = { 0.1f, 0.065f, 0.09f, 0.06f, 0.08f, 0.045f, 0.04f };
        for (int k = 0; k < pos.length; k++) {
            float cx = (float) (pos[k][0] * w), cy = (float) (pos[k][1] * h), r = Math.max(3f, h * tam[k]);
            c.drawCircle(cx, cy, r * 0.45f, halo);
            android.graphics.Path pt = new android.graphics.Path();
            for (int j = 0; j < 8; j++) {
                double an = j * Math.PI / 4; float rr = j % 2 == 0 ? r : r * 0.22f;
                float xx = cx + (float) (Math.cos(an) * rr), yy = cy + (float) (Math.sin(an) * rr);
                if (j == 0) pt.moveTo(xx, yy); else pt.lineTo(xx, yy);
            }
            pt.close();
            c.drawPath(pt, bl);
        }
    }

    // ---- SKINS ESPECIALES (no son metal): neón, fuego, arcoíris y holograma (igual que DvdConfig.TonoEspecial en la PC) ----
    static boolean esSkinEspecial(String s) { return "neon".equals(s) || "fuego".equals(s) || "arcoiris".equals(s) || "holograma".equals(s) || "alien".equals(s) || "noescape".equals(s); }

    static double[] hsv(double h, double s, double v) {
        h = (h % 1 + 1) % 1 * 6; int i = (int) h; double f = h - i, p = v * (1 - s), q = v * (1 - s * f), t = v * (1 - s * (1 - f));
        double r, g, b;
        switch (i) { case 0: r = v; g = t; b = p; break; case 1: r = q; g = v; b = p; break; case 2: r = p; g = v; b = t; break;
                     case 3: r = p; g = q; b = v; break; case 4: r = t; g = p; b = v; break; default: r = v; g = p; b = q; break; }
        return new double[] { r * 255, g * 255, b * 255 };
    }

    static double[] tramos(double pos, double[] puntos, int[][] colores) {
        pos = Math.max(0, Math.min(1, pos));
        int k = 0;
        while (k < puntos.length - 2 && pos > puntos[k + 1]) k++;
        double f = (pos - puntos[k]) / Math.max(1e-6, puntos[k + 1] - puntos[k]);
        return new double[] { colores[k][0] + (colores[k + 1][0] - colores[k][0]) * f, colores[k][1] + (colores[k + 1][1] - colores[k][1]) * f, colores[k][2] + (colores[k + 1][2] - colores[k][2]) * f };
    }

    static double[] tonoEspecial(String skin, double fx, double fy, int x, int y, double relieve) {
        double R, G, B;
        if ("neon".equals(skin)) {
            double borde = Math.min(1, Math.abs(relieve) * 1.8);
            double[] luz = relieve >= 0 ? new double[] { 255, 70, 210 } : new double[] { 60, 230, 255 };
            R = 45 + (luz[0] - 45) * borde; G = 8 + (luz[1] - 8) * borde; B = 70 + (luz[2] - 70) * borde;
            if (borde > 0.75) { double k = (borde - 0.75) / 0.25 * 0.8; R += (255 - R) * k; G += (255 - G) * k; B += (255 - B) * k; }
            double raya = 12 * Math.sin(fy * Math.PI * 14);
            R += raya; B += raya;
        } else if ("fuego".equals(skin)) {
            double llama = fy + 0.2 * Math.sin(fx * Math.PI * 9 + Math.sin(fx * 23) * 1.5) * (1 - fy)
                         + 0.07 * Math.sin(fx * 41 + fy * 13) + 0.05 * Math.sin(fx * 67 - fy * 29);
            double[] c = tramos(llama, new double[] { 0.0, 0.35, 0.62, 0.84, 1.0 },
                new int[][] { { 90, 5, 0 }, { 200, 30, 5 }, { 255, 120, 10 }, { 255, 200, 40 }, { 255, 250, 190 } });
            R = c[0]; G = c[1]; B = c[2];
            double k = relieve * 0.4;
            if (k > 0) { R += (255 - R) * k; G += (255 - G) * k; B += (255 - B) * k; } else { R *= 1 + k; G *= 1 + k; B *= 1 + k; }
        } else if ("arcoiris".equals(skin)) {
            double[] c = hsv(fx * 0.9 + fy * 0.25, 0.85, 1.0);
            double luz = 0.78 + relieve * 0.35 + (fy < 0.5 ? (0.5 - fy) * 0.35 : -(fy - 0.5) * 0.25);
            R = c[0] * luz; G = c[1] * luz; B = c[2] * luz;
        } else if ("noescape".equals(skin)) {
            // NO ESCAPE: rojo de pantalla rota, con líneas de tele, bordes corridos en cian y franjas de glitch (igual que la PC)
            double v = 0.5 + relieve * 0.45 + (fy < 0.5 ? (0.5 - fy) * 0.4 : -(fy - 0.5) * 0.3);
            v = Math.max(0, Math.min(1, v));
            R = 110 + 145 * v; G = 8 + 50 * v * v; B = 12 + 45 * v * v;
            if (relieve < -0.25) { double k = Math.min(1, (-relieve - 0.25) * 2); R += (0 - R) * k; G += (225 - G) * k; B += (255 - B) * k; }
            if (relieve > 0.45) { double k = (relieve - 0.45) * 1.6; R += (255 - R) * k; G += (235 - G) * k; B += (235 - B) * k; }
            double banda = ruido((y / 5) * 131 + 17);
            if (banda > 0.9) { R = 255; G = 255 - (255 - G) * 0.3; B = 255 - (255 - B) * 0.3; }
            else if (banda > 0.82) { R *= 0.25; G *= 0.25; B *= 0.25; }
            if (y % 3 == 0) { R *= 0.62; G *= 0.62; B *= 0.62; }
        } else if ("alien".equals(skin)) {
            // alien: piel verde con manchitas, bordes que brillan verde fosforescente y reflejo arriba (igual que la PC)
            double v = 0.55 + (fy < 0.5 ? (0.5 - fy) * 0.5 : -(fy - 0.5) * 0.35) + relieve * 0.35;
            double mancha = ruido((x / 9) * 31 + (y / 9) * 977) > 0.82 ? -0.12 : 0;
            v = Math.max(0, Math.min(1.1, v + mancha));
            R = 40 + 120 * v; G = 120 + 135 * v; B = 30 + 70 * v;
            double borde = Math.min(1, Math.abs(relieve) * 1.6);
            if (borde > 0.5) { double k = (borde - 0.5) * 1.2; R += (170 - R) * k; G += (255 - G) * k; B += (120 - B) * k; }
        } else {
            double[] c = hsv(fx * 0.6 + fy * 0.4 + relieve * 0.35 + 0.08 * Math.sin(fy * 40), 0.45, 1.0);
            double raya = (y % 4 < 2) ? 1.0 : 0.8;
            R = c[0] * raya; G = c[1] * raya; B = c[2] * raya;
            if (relieve > 0) { double k = relieve * 0.5; R += (255 - R) * k; G += (255 - G) * k; B += (255 - B) * k; }
        }
        double d1 = Math.abs(((fx + fy * 0.55) % 1.0) - 0.3);
        if (d1 < 0.05) { double k = (1 - d1 / 0.05) * ("neon".equals(skin) ? 0.25 : 0.55); R += (255 - R) * k; G += (255 - G) * k; B += (255 - B) * k; }
        return new double[] { Math.max(0, Math.min(255, R)), Math.max(0, Math.min(255, G)), Math.max(0, Math.min(255, B)) };
    }

    // relieve (-1..1): + en los bordes que miran a la luz (arriba a la izquierda), - en los de abajo a la derecha
    static double relieve(int[] alfa, int w, int h, int x, int y, int r) {
        double izq = x - r >= 0 ? alfa[y * w + x - r] : 0, der = x + r < w ? alfa[y * w + x + r] : 0;
        double arr = y - r >= 0 ? alfa[(y - r) * w + x] : 0, aba = y + r < h ? alfa[(y + r) * w + x] : 0;
        return ((der - izq) * 0.6 + (aba - arr) * 0.8) / 255.0;
    }

    // el color de metal de un punto (R, G, B). Igual que DvdConfig.TonoMetal en la PC.
    static double[] tonoMetal(int[][] tono, boolean diamante, double fx, double fy, int x, int y, double relieve) {
        double v;
        if (fy < 0.52) v = 0.92 - fy * 0.75;
        else v = 0.18 + (fy - 0.52) * 0.95;
        v += 0.06 * Math.sin(fy * Math.PI * 9 + fx * 3);
        if (diamante) {
            double u = fx * 7, t = fy * 3.5;
            int cx = (int) Math.floor(u), cy = (int) Math.floor(t);
            int cara = (u - cx) > (t - cy) ? 1 : 0;
            double brillo = ruido(cx * 73 + cy * 151 + cara * 29 + 7);
            v = v * 0.45 + (0.25 + brillo * 0.75) * 0.55;
        } else v += (ruido(y * 131 + (x / 24) * 7) - 0.5) * 0.07 + (ruido(y * 977 + x / 3) - 0.5) * 0.035;
        v += relieve * 0.42;
        v = Math.max(0, Math.min(1, v));
        double pos = v * 3; int k = Math.min(2, (int) pos); double f = pos - k;
        double R = tono[k][0] + (tono[k + 1][0] - tono[k][0]) * f;
        double G = tono[k][1] + (tono[k + 1][1] - tono[k][1]) * f;
        double B = tono[k][2] + (tono[k + 1][2] - tono[k][2]) * f;
        if (diamante) {
            double fase = (fx * 2.2 + fy * 1.3) * Math.PI * 2;
            R += 22 * Math.sin(fase); G += 22 * Math.sin(fase + 2.09); B += 22 * Math.sin(fase + 4.19);
        }
        double d1 = Math.abs(((fx + fy * 0.55) % 1.0) - 0.3), d2 = Math.abs(((fx + fy * 0.55) % 1.0) - 0.42);
        double k2 = 0;
        if (d1 < 0.06) k2 = Math.max(k2, (1 - d1 / 0.06) * 0.7);
        if (d2 < 0.025) k2 = Math.max(k2, (1 - d2 / 0.025) * 0.45);
        if (relieve > 0.5) k2 = Math.max(k2, (relieve - 0.5) * 1.2);
        R += (255 - R) * k2; G += (255 - G) * k2; B += (255 - B) * k2;
        return new double[] { Math.max(0, Math.min(255, R)), Math.max(0, Math.min(255, G)), Math.max(0, Math.min(255, B)) };
    }

    static int ganados(long esquinas, long ms, String esp) {
        int n = 0;
        for (long m : LOGROS_ESQUINAS) if (esquinas >= m) n++;
        for (int h : LOGROS_HORAS) if (ms >= h * 3600_000L) n++;
        for (String id : ESPECIALES_ID) if (tieneEspecial(esp, id)) n++;
        return n;
    }
    static int ganados(Context c) { return ganados(totalEsquinas(c), totalMs(c), especiales(c)); }

    static void logro(String puntosYNombre) {
        Cheats.logroTrofeo = 0;
        Cheats.logroSecreto = false;
        Cheats.logroTexto = puntosYNombre;
        Cheats.logroNanos = System.nanoTime();
    }

    // trofeo n (1 bronce, 2 plata, 3 oro); con espera, sale después del aviso del logro
    static void trofeo(int n, boolean conEspera) {
        if (conEspera) { Cheats.trofeoPendiente = n; Cheats.trofeoDesde = System.nanoTime() + 5_400_000_000L; return; }
        Cheats.logroTrofeo = n;
        Cheats.logroSecreto = false;
        Cheats.logroTexto = n == 5 ? NOMBRE_PLATINO : NOMBRES_TROFEOS[n - 1];
        Cheats.logroNanos = System.nanoTime();
    }

    static Context appCtx;   // para saber si tienes el logro secreto al ganar el diamante
    static void revisarTrofeos(int antes, int ahora) {
        for (int t = LOGROS_PARA_TROFEO.length - 1; t >= 0; t--)
            if (antes < LOGROS_PARA_TROFEO[t] && ahora >= LOGROS_PARA_TROFEO[t]) {
                trofeo(t + 1, true);
                try { if (t == 3 && appCtx != null && tieneAlien(appCtx)) Cheats.platinoPendiente = true; } catch (Exception ignored) { }
                return;
            }
    }

    static synchronized long totalEsquinas(Context c) { return p(c).getLong("total", 0) + pendTotal; }
    static synchronized long totalMs(Context c) { return p(c).getLong("ms", 0) + pendMs; }

    // v: 1 = arriba, h: 1 = izquierda (igual que en DvdView)
    static synchronized void esquina(Context c, int v, int h, int sesion) {
        long antes = p(c).getLong("total", 0) + pendTotal;
        long ms = p(c).getLong("ms", 0) + pendMs;
        pendTotal++;
        pendEsq[(v == 1 ? 0 : 2) + (h == 1 ? 0 : 1)]++;
        recordSesion = Math.max(recordSesion, sesion);
        for (int i = 0; i < LOGROS_ESQUINAS.length; i++)
            if (antes < LOGROS_ESQUINAS[i] && antes + 1 >= LOGROS_ESQUINAS[i]) { logro(NOMBRES_ESQUINAS[i]); anotarFecha(c, "esq" + i); }
        String esp = especiales(c);
        revisarTrofeos(ganados(antes, ms, esp), ganados(antes + 1, ms, esp));
        guardarSiToca(c);
    }

    static synchronized void tiempo(Context c, float dt) {
        long antes = p(c).getLong("ms", 0) + pendMs;
        pendMs += (long) (dt * 1000);
        long despues = antes + (long) (dt * 1000);
        for (int i = 0; i < LOGROS_HORAS.length; i++) {
            long ms = LOGROS_HORAS[i] * 3600_000L;
            if (antes < ms && despues >= ms) { logro(NOMBRES_HORAS[i]); anotarFecha(c, "hor" + i); }
        }
        long esq = p(c).getLong("total", 0) + pendTotal;
        String esp = especiales(c);
        revisarTrofeos(ganados(esq, antes, esp), ganados(esq, despues, esp));
        guardarSiToca(c);
    }

    static void guardarSiToca(Context c) {
        if (System.currentTimeMillis() - ultimoGuardado > 10000) guardar(c);
    }

    static synchronized void guardar(Context c) {
        ultimoGuardado = System.currentTimeMillis();
        try {
            SharedPreferences sp = p(c);
            SharedPreferences.Editor e = sp.edit();
            e.putLong("total", sp.getLong("total", 0) + pendTotal);
            for (int i = 0; i < 4; i++) e.putLong(CLAVES[i], sp.getLong(CLAVES[i], 0) + pendEsq[i]);
            e.putLong("ms", sp.getLong("ms", 0) + pendMs);
            if (recordSesion > sp.getInt("record", 0)) e.putInt("record", recordSesion).putLong("fecha", System.currentTimeMillis());
            e.apply();
            pendTotal = 0; pendMs = 0;
            for (int i = 0; i < 4; i++) pendEsq[i] = 0;
        } catch (Exception ignored) { }
        WidgetDvd.actualizar(c);   // el widget de la pantalla de inicio enseña los números nuevos
    }

    static synchronized int record(Context c) { return Math.max(p(c).getInt("record", 0), recordSesion); }

    // texto para la pantalla de ajustes (incluye lo que todavía no se guarda)
    static synchronized String texto(Context c) {
        SharedPreferences sp = p(c);
        long total = sp.getLong("total", 0) + pendTotal;
        int mas = -1; long max = 0;
        for (int i = 0; i < 4; i++) {
            long n = sp.getLong(CLAVES[i], 0) + pendEsq[i];
            if (n > max) { max = n; mas = i; }
        }
        long ms = sp.getLong("ms", 0) + pendMs;
        long seg = ms / 1000;
        boolean en = IdiomaCel.ingles;
        StringBuilder logros = new StringBuilder(en ? "Achievements:" : "Logros:");
        for (long n : LOGROS_ESQUINAS) logros.append(total >= n ? "  ★ " : "  ☆ ").append(n);
        logros.append("  ·");
        for (int hh : LOGROS_HORAS) logros.append(ms >= hh * 3600_000L ? "  ★ " : "  ☆ ").append(hh).append(" h");
        String t = seg >= 3600 ? (seg / 3600) + " h " + (seg % 3600 / 60) + " min"
                 : seg >= 60 ? (seg / 60) + " min" : seg + " s";
        if (en) {
            String[] nom = { "Top left", "Top right", "Bottom left", "Bottom right" };
            return "Total corners: " + total
                + (mas >= 0 ? "   ·   Most hit: " + nom[mas] + " (" + max + ")" : "")
                + "\nTime bouncing: " + t
                + "\n" + logros
                + "\n(cheats like LANZAR, SOLO or TURBO don't count)";
        }
        return "Esquinas en total: " + total
            + (mas >= 0 ? "   ·   La que más: " + NOMBRES[mas] + " (" + max + ")" : "")
            + "\nTiempo rebotando: " + t
            + "\n" + logros
            + "\n(con trucos como LANZAR, SOLO o TURBO no cuentan)";
    }
}

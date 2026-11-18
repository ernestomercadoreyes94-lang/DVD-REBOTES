package com.dvd.rebote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Random;

// Dibuja y mueve todos los DVDs, con el MISMO dibujo que la versión de Windows.
// Ocupa toda la pantalla, es transparente y no recibe toques.
public class DvdView extends View {

    public interface OpacityListener { void onOpacity(float alpha); }

    // Con más de este número de DVDs se usa el modo ligero (sin brillo grande ni anillo)
    static final int LIMITE_MODO_LIGERO = 25;
    // Medidas en "unidades" iguales a las de Windows (logo 220x110, disco 150x150, brillo 70)
    static final float PAD = 70f;

    static class Logo {
        float x, y, vx, vy, spin;
        int color;
        double ultRebote = -9; boolean reboteX;   // cuándo pegó en una pared (REBOTE ÚNICO de las skins de código)
        double lastCorner = -9999, glowStart = -1, glowUntil = -1;
        // modo solo esquinas (recorrido "desdoblado"): de (u0,v0) a la esquina (a,b)
        boolean soloActive;
        double u0, v0, t;    // inicio (fracción de pantalla) y avance 0..1
        int a, b;            // esquina destino desdoblada (enteros)
        int segX, segY;      // tramo actual (cambia en cada rebote con una pared)
        // estela: últimas posiciones (anillo circular)
        final float[] hx = new float[MAX_ESTELA], hy = new float[MAX_ESTELA];
        int hCount, hPos;
        double hLast = -9999;
        double nextCaos = 0;   // cheat CAOS: cuándo cambia de dirección
        // cheat LANZAR: agarrado con el dedo, y el impulso con el que lo aventaste (se calma solo)
        boolean agarrado;
        boolean inclinado;   // cheat INCLINAR: su rapidez la decide la gravedad
        float lanzamiento = 1f; double lanzadoEn = -1;
    }

    static final int MAX_ESTELA = 8;
    final Paint trailPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    android.os.Vibrator vibrador;
    double lastVibe = -9999;

    final ArrayList<Logo> logos = new ArrayList<>();
    final Random rnd = new Random();
    final int[] palette = new int[24];
    final HashMap<Integer, Bitmap> sprites = new HashMap<>();
    final HashMap<Integer, Bitmap> halos = new HashMap<>();
    String cacheKey = "";
    final float density, unidad;   // unidad = píxeles del cel por cada píxel de Windows
    int limite;                                  // máximo de DVDs por la RAM (el código ROOT lo quita)
    int limiteToken = Cheats.limiteToken;
    int limpio;                                  // esquinas de esta vez SIN trucos (para el récord)
    OpacityListener opacityListener;
    int lastOpacity = -1;

    // Estadísticas: solo en memoria, no se guardan
    int total, supIzq, supDer, infIzq, infDer;
    String ultima = "-";
    int lastReset;
    double msgStart = -1, msgUntil = -1, lastSound = -9999;
    int msgColor = Color.WHITE;
    Path msgPath; String msgPathText = "";

    long lastNanos = 0;
    ToneGenerator tone;

    final Paint spriteSmooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    final Paint spriteFast = new Paint();
    final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint panelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Typeface black = Typeface.create("sans-serif-black", Typeface.NORMAL);

    public DvdView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        unidad = density * 0.6f;
        limite = Config.limiteCantidad(c);
        for (int i = 0; i < palette.length; i++) palette[i] = Color.HSVToColor(new float[]{i * 360f / palette.length, 0.75f, 1f});
        Estadisticas.empezarEvento();   // EVENTO del panel (Navidad, Halloween, Año Nuevo)
        ringPaint.setStyle(Paint.Style.STROKE);
        lastReset = Config.actual.reiniciarContador;
        // sonido de esquina por el volumen MULTIMEDIA (el de notificaciones suele estar bajo o silenciado)
        try { tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 90); } catch (Exception ignored) { }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                android.os.VibratorManager vm = c.getSystemService(android.os.VibratorManager.class);
                if (vm != null) vibrador = vm.getDefaultVibrator();
            } else {
                vibrador = (android.os.Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            }
        } catch (Exception ignored) { }
    }

    // Vibración corta al tocar una esquina (si está activada)
    void vibrar(double now) {
        if (vibrador == null || !vibrador.hasVibrator() || now - lastVibe < 0.15) return;
        lastVibe = now;
        try {
            vibrador.vibrate(android.os.VibrationEffect.createOneShot(70, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) { }
    }

    void setOpacityListener(OpacityListener l) { opacityListener = l; }

    // ---- cheat LANZAR: agarrar un DVD con el dedo, arrastrarlo y aventarlo ----
    public interface TocableListener { void onTocable(boolean tocable); }
    TocableListener tocableListener;
    boolean tocableActual;
    Logo enDedo;
    float dedoDx, dedoDy;
    android.view.VelocityTracker rastreo;
    long ultimoToqueVacio;

    void setTocableListener(TocableListener l) { tocableListener = l; }

    float toqueX, toqueY; long toqueEn; boolean seMovio;

    // cheat TOCA: al tocar un DVD se duplican TODOS (si hay 10, quedan 20).
    // Cada uno se parte en dos y las dos mitades salen disparadas hacia lados distintos.
    void duplicar(Logo tocado, Config cfg) {
        if (logos.size() >= limite) {
            Cheats.msg = "¡Ya no caben más DVDs en tu cel! (" + logos.size() + ")";
            Cheats.msgNanos = System.nanoTime();
            return;
        }
        int antes = logos.size();
        int cuantos = Math.min(antes, limite - antes);   // si no caben todos, se duplican los que quepan
        for (int i = 0; i < cuantos; i++) partirEnDos(logos.get(i), cfg);
        Cheats.extra += cuantos;   // así no se borran al revisar cuántos DVDs debe haber
        Cheats.msg = "¡DUPLICADOS! " + antes + " → " + logos.size() + " DVDs";
        Cheats.msgNanos = System.nanoTime();
    }

    void partirEnDos(Logo L, Config cfg) {
        Logo n = new Logo();
        n.x = L.x; n.y = L.y; n.spin = L.spin;
        // se esparcen: cada uno sale disparado hacia un lado distinto (casi contrarios), 5 veces más rápido,
        // y en 2.5 s se calman (con INCLINAR conservan su rapidez actual)
        float r = L.inclinado ? Math.max(1f, (float) Math.sqrt(L.vx * L.vx + L.vy * L.vy)) : 1f;
        double ang = rnd.nextDouble() * Math.PI * 2, abre = (rnd.nextDouble() - 0.5) * 0.9;
        L.vx = (float) Math.cos(ang) * r; L.vy = (float) Math.sin(ang) * r;
        n.vx = (float) Math.cos(ang + Math.PI + abre) * r; n.vy = (float) Math.sin(ang + Math.PI + abre) * r;
        double ahora = System.nanoTime() / 1e9;
        L.lanzamiento = n.lanzamiento = 5f;
        L.lanzadoEn = n.lanzadoEn = ahora;
        L.soloActive = false;
        n.color = cfg.cambiarColor ? palette[rnd.nextInt(palette.length)] : L.color;
        n.inclinado = L.inclinado;
        logos.add(n);
        if (cfg.cambiarColor) newColor(L);
    }

    void soltar() {
        if (enDedo != null) enDedo.agarrado = false;
        enDedo = null;
        if (rastreo != null) { rastreo.recycle(); rastreo = null; }
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent ev) {
        if (!Cheats.lanzar && !Cheats.toca) return false;
        Config cfg = Config.actual;
        float x = ev.getX(), y = ev.getY(), w = W(cfg), h = H(cfg);
        switch (ev.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN: {
                soltar();
                // el DVD que está más arriba (el último que se dibuja) y que tenga el dedo encima
                // (con un poco de margen para que sea fácil atinarle)
                float m = 16 * density;
                for (int i = logos.size() - 1; i >= 0; i--) {
                    Logo L = logos.get(i);
                    if (x >= L.x - m && x <= L.x + w + m && y >= L.y - m && y <= L.y + h + m) { enDedo = L; break; }
                }
                if (enDedo == null) {
                    // dos toques seguidos donde no hay DVD = salir de LANZAR y TOCA (para usar el cel normal)
                    long t = System.currentTimeMillis();
                    if (t - ultimoToqueVacio < 350) {
                        Cheats.lanzar = false; Cheats.toca = false;
                        Cheats.msg = "LANZAR / TOCA DESACTIVADO";
                        Cheats.msgNanos = System.nanoTime();
                    }
                    ultimoToqueVacio = t;
                    return true;
                }
                toqueX = x; toqueY = y; toqueEn = System.currentTimeMillis(); seMovio = false;
                // con LANZAR se agarra; con TOCA solo, se queda donde está hasta soltar el dedo
                if (Cheats.lanzar) { enDedo.agarrado = true; enDedo.lanzadoEn = -1; }
                dedoDx = x - enDedo.x; dedoDy = y - enDedo.y;
                rastreo = android.view.VelocityTracker.obtain();
                rastreo.addMovement(ev);
                return true;
            }
            case android.view.MotionEvent.ACTION_MOVE:
                if (enDedo != null) {
                    if (Math.hypot(x - toqueX, y - toqueY) > 12 * density) seMovio = true;
                    if (Cheats.lanzar) {
                        enDedo.x = Math.max(0, Math.min(getWidth() - w, x - dedoDx));
                        enDedo.y = Math.max(0, Math.min(getHeight() - h, y - dedoDy));
                    }
                    if (rastreo != null) rastreo.addMovement(ev);
                }
                return true;
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                // TOCA: un toque rápido (sin arrastrar) duplica ese DVD
                boolean esToque = !seMovio && System.currentTimeMillis() - toqueEn < 400
                    && ev.getActionMasked() == android.view.MotionEvent.ACTION_UP;
                if (enDedo != null && Cheats.toca && esToque) {
                    duplicar(enDedo, cfg);
                    soltar();
                    return true;
                }
                if (enDedo != null && rastreo != null && Cheats.lanzar) {
                    rastreo.addMovement(ev);
                    rastreo.computeCurrentVelocity(1000);   // píxeles por segundo
                    float vx = rastreo.getXVelocity(), vy = rastreo.getYVelocity();
                    float rapidez = (float) Math.sqrt(vx * vx + vy * vy);
                    if (rapidez > 150 * density) {
                        // sale en la dirección del dedo, tan rápido como lo aventaste (hasta 10 veces la normal)
                        enDedo.vx = vx / rapidez; enDedo.vy = vy / rapidez;
                        enDedo.lanzamiento = Math.max(1f, Math.min(10f, rapidez / Math.max(1f, vel(cfg))));
                        enDedo.lanzadoEn = System.nanoTime() / 1e9;
                    }
                    enDedo.soloActive = false;
                    if (cfg.cambiarColor) newColor(enDedo);
                }
                soltar();
                return true;
        }
        return true;
    }

    // ---- cheat AGITAR: sensor de movimiento (acelerómetro) ----
    // Solo se escucha el sensor mientras el código está activo (así no gasta batería).
    android.hardware.SensorManager sensores;
    android.hardware.SensorEventListener oyente;
    volatile int sacudidas;
    int sacudidasHechas;
    long ultimaSacudida;
    double impulsoHasta = -1;

    // gravedad vista en la pantalla (m/s²), suavizada; la usa el cheat INCLINAR
    volatile float gravX, gravY;

    void revisarSensor() {
        boolean quiero = Cheats.agitar || Cheats.inclinar;
        if (quiero && oyente == null) {
            sensores = (android.hardware.SensorManager) getContext().getSystemService(Context.SENSOR_SERVICE);
            android.hardware.Sensor acel = sensores == null ? null : sensores.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER);
            if (acel == null) return;
            oyente = new android.hardware.SensorEventListener() {
                float px, py, pz; boolean hayPrevio;
                public void onSensorChanged(android.hardware.SensorEvent e) {
                    float x = e.values[0], y = e.values[1], z = e.values[2];
                    // Dos formas de notar una sacudida (con cualquiera basta):
                    //  1) la fuerza total se aleja mucho de 1 g (quieto = 1 g por la gravedad)
                    //  2) la aceleración cambia de golpe entre una lectura y la siguiente
                    double g = Math.sqrt(x * x + y * y + z * z) / android.hardware.SensorManager.GRAVITY_EARTH;
                    double salto = hayPrevio ? Math.sqrt((x - px) * (x - px) + (y - py) * (y - py) + (z - pz) * (z - pz)) : 0;
                    px = x; py = y; pz = z; hayPrevio = true;
                    long t = System.currentTimeMillis();
                    if (Cheats.agitar && (Math.abs(g - 1) > 0.55 || salto > 9) && t - ultimaSacudida > 400) { ultimaSacudida = t; sacudidas++; }

                    // INCLINAR: hacia dónde "cae" en la pantalla, según cómo esté girada la pantalla
                    int rot = android.view.Surface.ROTATION_0;
                    try { if (getDisplay() != null) rot = getDisplay().getRotation(); } catch (Exception ignored) { }
                    float sx, sy;
                    switch (rot) {
                        case android.view.Surface.ROTATION_90:  sx = -y; sy = x;  break;
                        case android.view.Surface.ROTATION_180: sx = -x; sy = -y; break;
                        case android.view.Surface.ROTATION_270: sx = y;  sy = -x; break;
                        default:                                sx = x;  sy = y;  break;
                    }
                    // el sensor marca lo contrario de la gravedad en X; en Y la pantalla crece hacia abajo
                    gravX += (-sx - gravX) * 0.2f;
                    gravY += (sy - gravY) * 0.2f;
                }
                public void onAccuracyChanged(android.hardware.Sensor s, int a) { }
            };
            sensores.registerListener(oyente, acel, android.hardware.SensorManager.SENSOR_DELAY_GAME);
        } else if (!quiero && oyente != null) {
            apagarSensor();
        }
    }

    void apagarSensor() {
        if (sensores != null && oyente != null) sensores.unregisterListener(oyente);
        oyente = null;
    }

    void release() {
        apagarSensor();
        if (tone != null) { tone.release(); tone = null; }
        clearCache();
    }

    static boolean disco(Config c) { return "disco".equals(c.estilo); }
    static boolean reloj(Config c) { return "reloj".equals(c.estilo); }

    // ---- Estilo RELOJ: un cronómetro con el TIEMPO QUE LLEVA REBOTANDO el DVD es lo que rebota, en vez del logo ----
    // (sin contar la pausa). Ocupa la misma caja que el logo (220x110) y se redibuja cada segundo.
    double tiempoRebotando;
    String horaReloj() {
        long s = (long) tiempoRebotando;
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
                         : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    Path relojForma() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextSize(100);
        String h = horaReloj();
        Path path = new Path();
        p.getTextPath(h, 0, h.length(), 0, 0, path);
        RectF b = new RectF();
        path.computeBounds(b, true);
        if (b.width() <= 0 || b.height() <= 0) return path;
        float k = Math.min((220 - 8) / b.width(), (110 - 8) / b.height());   // tan grande como quepa, sin deformar
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postTranslate(-b.left, -b.top);
        m.postScale(k, k);
        m.postTranslate((220 - b.width() * k) / 2, (110 - b.height() * k) / 2);
        path.transform(m);
        return path;
    }
    // con TROLL la caja es cuadrada (la imagen es cuadrada)
    static float baseW(Config c) { return disco(c) || Cheats.troll ? 150f : 220f; }
    static float baseH(Config c) { return disco(c) || Cheats.troll ? 150f : 110f; }
    float escala(Config c) { return unidad * c.tamano / 100f * (Cheats.gigante ? 2f : 1f) * (Cheats.enano ? 0.5f : 1f); }
    static float vel(Config c) { return c.velocidad * (Cheats.turbo ? 2f : 1f) * (Cheats.lento ? 0.5f : 1f) * (Cheats.hiper ? 4f : 1f) * Cheats.easter * Cheats.errorVel; }
    static boolean pausado(Config c) { return c.pausado || Cheats.congelado || Cheats.pausaPantallazo; }
    // con INCLINAR el modo solo esquinas se pausa (la gravedad decide el camino)
    static boolean solo(Config c) { return (c.modoSoloEsquinas ^ Cheats.soloCheat) && !Cheats.inclinar; }
    int esquinaToken = Cheats.esquinaToken, resetToken = Cheats.resetToken;
    int reversaToken = Cheats.reversaToken, teleToken = Cheats.teleToken;
    float W(Config c) { return baseW(c) * escala(c); }
    float H(Config c) { return baseH(c) * escala(c); }

    @Override
    protected void onDraw(Canvas canvas) {
        Config cfg = Config.actual;
        long nowN = System.nanoTime();
        float dt = lastNanos == 0 ? 0 : Math.min(0.05f, (nowN - lastNanos) / 1e9f);
        lastNanos = nowN;
        double now = nowN / 1e9;
        // mientras está el pantallazo "No command" los DVDs no se dibujan (se quedan donde estaban)
        if (Cheats.ocultarPantallazo) { postInvalidateOnAnimation(); return; }

        if (cfg.opacidad != lastOpacity && opacityListener != null) {
            lastOpacity = cfg.opacidad;
            opacityListener.onOpacity(Math.min(0.8f, cfg.opacidad / 100f));
        }
        if (cfg.reiniciarContador != lastReset) {
            lastReset = cfg.reiniciarContador;
            total = supIzq = supDer = infIzq = infDer = 0; ultima = "-"; totalActual = 0; limpio = 0;
        }
        if (Cheats.limiteToken != limiteToken) {   // código ROOT: se vuelve a leer el límite de DVDs
            limiteToken = Cheats.limiteToken;
            limite = Config.limiteCantidad(getContext());
        }

        revisarSensor();
        // cheats LANZAR y TOCA: la capa de los DVDs recibe toques solo mientras uno está activo
        boolean quieroToques = Cheats.lanzar || Cheats.toca;
        if (quieroToques != tocableActual && tocableListener != null) {
            tocableActual = quieroToques;
            tocableListener.onTocable(tocableActual);
            if (!tocableActual) soltar();
        }
        if (sacudidas != sacudidasHechas) {
            // cheat AGITAR: el cel se sacudió -> cada DVD sale disparado hacia un lado al azar
            sacudidasHechas = sacudidas;
            impulsoHasta = now + 1.5;
            for (Logo L : logos) {
                double ang = rnd.nextDouble() * Math.PI * 2;
                L.vx = (float) Math.cos(ang); L.vy = (float) Math.sin(ang);
                L.soloActive = false;
            }
            // aviso en pantalla + vibración cortita para que sepas que la sacudida se notó
            Cheats.msg = "¡SACUDIDA!";
            Cheats.msgNanos = System.nanoTime();
            if (vibrador != null && vibrador.hasVibrator()) {
                try { vibrador.vibrate(android.os.VibrationEffect.createOneShot(60, android.os.VibrationEffect.DEFAULT_AMPLITUDE)); } catch (Exception ignored) { }
            }
        }
        if (Cheats.resetToken != resetToken) {
            resetToken = Cheats.resetToken;
            total = supIzq = supDer = infIzq = infDer = 0; ultima = "-"; totalActual = 0; limpio = 0;
        }
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            syncCount(cfg, w, h);
            if (Cheats.esquinaToken != esquinaToken) { esquinaToken = Cheats.esquinaToken; aimAtCorner(cfg, w, h); }
            if (Cheats.reversaToken != reversaToken) {
                // cheat REVERSA: todos dan la vuelta
                reversaToken = Cheats.reversaToken;
                for (Logo L : logos) { L.vx = -L.vx; L.vy = -L.vy; L.soloActive = false; }
            }
            if (Cheats.teleToken != teleToken) {
                // cheat TELETRANSPORTE: cada DVD aparece en un lugar al azar
                teleToken = Cheats.teleToken;
                for (Logo L : logos) {
                    L.x = rnd.nextFloat() * Math.max(1, w - W(cfg));
                    L.y = rnd.nextFloat() * Math.max(1, h - H(cfg));
                    L.soloActive = false; L.hCount = 0;
                }
            }
            checkCache(cfg);
            float maxX = Math.max(0, w - W(cfg)), maxY = Math.max(0, h - H(cfg));
            float dtMov = dt * escalaLenta(cfg, now, dt, maxX, maxY);   // CÁMARA LENTA (opción): cerca de una esquina todo va lento
            for (int i = 0, n = logos.size(); i < n; i++) move(logos.get(i), cfg, now, dtMov, maxX, maxY);
            if (cfg.choque && !solo(cfg) && !pausado(cfg)) chocar(cfg);
            // tiempo rebotando (sin pausa y sin trucos)
            if (!pausado(cfg) && !Cheats.trucoActivo(cfg)) Estadisticas.tiempo(getContext(), dt);
            if (!pausado(cfg)) tiempoRebotando += dt;   // lo que enseña el estilo RELOJ
            drawAll(canvas, cfg, now);
        }
        postInvalidateOnAnimation();
    }

    void syncCount(Config cfg, int w, int h) {
        int objetivo = (int) Math.min((long) cfg.cantidad + Cheats.extra, limite); // nunca más de lo que aguanta la RAM del cel
        while (logos.size() < objetivo) {
            Logo L = new Logo();
            double ang = rnd.nextDouble() * Math.PI / 3 + Math.PI / 12 + rnd.nextInt(4) * Math.PI / 2;
            L.vx = (float) Math.cos(ang); L.vy = (float) Math.sin(ang);
            L.x = rnd.nextFloat() * Math.max(1, w - W(cfg));
            L.y = rnd.nextFloat() * Math.max(1, h - H(cfg));
            L.spin = rnd.nextInt(360);
            L.color = (logos.isEmpty() || !cfg.cambiarColor) ? cfg.color : palette[rnd.nextInt(palette.length)];
            logos.add(L);
        }
        while (logos.size() > objetivo) logos.remove(logos.size() - 1);
        if (!cfg.cambiarColor) for (int i = 0, n = logos.size(); i < n; i++) logos.get(i).color = cfg.color;
    }

    // Lados: 0 = ninguno. Así no se crean textos en cada rebote.
    static final String[] V = {"", "Superior", "Inferior"}, HZ = {"", "izquierda", "derecha"};

    // ---- CÁMARA LENTA (opción; igual que en la PC): si un DVD va a llegar a una esquina en menos de 0.35 s,
    //      todo va a la quinta parte de rápido; tras la esquina sigue lento un momento y vuelve suave.
    //      Solo con 10 DVDs o menos. También en el modo solo esquinas (ahí se sabe exacto cuánto falta). El tiempo de los logros cuenta normal.
    float lenta = 1f; double lentaHasta;
    float escalaLenta(Config cfg, double now, float dt, float maxX, float maxY) {
        if (!cfg.camaraLenta || pausado(cfg) || logos.size() > 10) { lenta = 1f; return 1f; }
        float tol = Math.max(4f, cfg.toleranciaEsquinaPx * density);
        boolean modoSolo = solo(cfg);
        for (int i = 0, n = logos.size(); i < n; i++) {
            Logo L = logos.get(i);
            if (L.agarrado) continue;
            if (modoSolo) {   // modo solo esquinas: lo que falta del recorrido entre la rapidez normal = segundos que faltan
                if (!L.soloActive) continue;
                double rx = Math.max(1.0, maxX), ry = Math.max(1.0, maxY), du = L.a - L.u0, dv = L.b - L.v0;
                double largo = Math.sqrt(du * rx * du * rx + dv * ry * dv * ry);
                if ((1.0 - L.t) * largo / Math.max(1.0, vel(cfg)) < 0.35) lentaHasta = Math.max(lentaHasta, now + 0.25);
                continue;
            }
            float vx = L.vx * vel(cfg), vy = L.vy * vel(cfg);
            if (Math.abs(vx) < 1 || Math.abs(vy) < 1) continue;
            float tx = vx > 0 ? (maxX - L.x) / vx : L.x / -vx;
            float ty = vy > 0 ? (maxY - L.y) / vy : L.y / -vy;
            if (tx < 0 || ty < 0 || Math.min(tx, ty) > 0.35f) continue;
            float falta = tx < ty ? (ty - tx) * Math.abs(vy) : (tx - ty) * Math.abs(vx);
            if (falta <= tol) lentaHasta = Math.max(lentaHasta, now + 0.25);
        }
        float objetivo = now < lentaHasta ? 0.2f : 1f;
        lenta += (objetivo - lenta) * Math.min(1f, dt * (objetivo < lenta ? 14f : 3f));
        return lenta;
    }

    void move(Logo L, Config cfg, double now, float dt, float maxX, float maxY) {
        if (L.agarrado) return; // lo tienes en el dedo (cheat LANZAR)
        if (solo(cfg)) { moveSolo(L, cfg, now, dt, maxX, maxY); return; }
        L.soloActive = false;
        if (pausado(cfg)) return;

        // cheat INCLINAR: la gravedad del cel empuja al DVD (como una canica en una caja).
        // Aquí la dirección (vx, vy) también lleva la rapidez: más largo = más rápido.
        if (Cheats.inclinar && oyente != null) {
            float k = 0.35f * dt;   // qué tanto jala la gravedad
            L.vx += gravX * k; L.vy += gravY * k;
            float r = (float) Math.sqrt(L.vx * L.vx + L.vy * L.vy);
            if (r > 4f) { L.vx *= 4f / r; L.vy *= 4f / r; }   // como mucho 4 veces la velocidad normal
            L.vx *= (float) Math.exp(-0.25 * dt); L.vy *= (float) Math.exp(-0.25 * dt); // un poco de roce
            L.inclinado = true;
        } else if (L.inclinado) {
            // al quitar INCLINAR vuelve a su velocidad normal
            L.inclinado = false;
            float r = (float) Math.sqrt(L.vx * L.vx + L.vy * L.vy);
            if (r < 1e-3f) { double a = rnd.nextDouble() * Math.PI * 2; L.vx = (float) Math.cos(a); L.vy = (float) Math.sin(a); }
            else { L.vx /= r; L.vy /= r; }
        }

        // cheat CAOS: cada DVD cambia de dirección al azar cada poco tiempo
        if (Cheats.caos && now >= L.nextCaos) {
            L.nextCaos = now + 0.4 + rnd.nextDouble() * 0.6;
            double ang = rnd.nextDouble() * Math.PI * 2;
            L.vx = (float) Math.cos(ang); L.vy = (float) Math.sin(ang);
        }

        // después de una sacudida van hasta 4 veces más rápido y se calman en 1.5 s
        float imp = 1f + 3f * (float) Math.max(0, (impulsoHasta - now) / 1.5);
        // aventado con el dedo: sale a la velocidad del dedo y en 2.5 s regresa a la normal
        if (L.lanzadoEn >= 0) {
            double t = (now - L.lanzadoEn) / 2.5;
            if (t >= 1) L.lanzadoEn = -1;
            else imp *= (float) (1 + (L.lanzamiento - 1) * (1 - t) * (1 - t));
        }
        L.x += L.vx * vel(cfg) * imp * dt;
        L.y += L.vy * vel(cfg) * imp * dt;
        L.spin = (L.spin + 120f * dt) % 360f;

        int hs = 0, vs = 0;
        boolean hitX = false, hitY = false;
        if (L.x <= 0) { L.x = 0; L.vx = Math.abs(L.vx); hitX = true; hs = 1; }
        else if (L.x >= maxX) { L.x = maxX; L.vx = -Math.abs(L.vx); hitX = true; hs = 2; }
        if (L.y <= 0) { L.y = 0; L.vy = Math.abs(L.vy); hitY = true; vs = 1; }
        else if (L.y >= maxY) { L.y = maxY; L.vy = -Math.abs(L.vy); hitY = true; vs = 2; }
        if (!hitX && !hitY) return;
        L.ultRebote = now; L.reboteX = hitX;

        if (cfg.cambiarColor) newColor(L);
        boolean paredEsX = hitX, paredIzqOArriba = hitX ? hs == 1 : vs == 1;   // dónde pegó (chispas de la skin)
        float tol = cfg.toleranciaEsquinaPx * density;
        boolean corner = hitX && hitY;
        if (!corner && hitX) {
            if (L.y <= tol) { corner = true; vs = 1; }
            else if (maxY - L.y <= tol) { corner = true; vs = 2; }
        } else if (!corner && hitY) {
            if (L.x <= tol) { corner = true; hs = 1; }
            else if (maxX - L.x <= tol) { corner = true; hs = 2; }
        }
        if (corner && now - L.lastCorner > 0.4) {
            L.lastCorner = now;
            registerCorner(L, cfg, vs, hs, now);
        } else if (!corner) chispasPared(L, cfg, now, paredEsX, paredIzqOArriba);
    }

    // ---- Modo solo esquinas: rebota DE VERDAD (línea recta, choca con las paredes) ----
    // pero con el ángulo justo para que cada recorrido termine en una esquina: si cruza
    // m anchos de pantalla mientras cruza n altos (m y n sin divisores en común), llega a una
    // esquina tras varios rebotes sin tocar otra antes. Posición exacta "desdoblando" los rebotes.
    static final int[][] PARES = {{1,1},{1,2},{2,1},{2,3},{3,2},{1,3},{3,1},{3,4},{4,3},{2,5},{5,2},{3,5},{5,3}};

    void moveSolo(Logo L, Config cfg, double now, float dt, float maxX, float maxY) {
        double rx = Math.max(1.0, maxX), ry = Math.max(1.0, maxY);
        if (!L.soloActive) {
            L.soloActive = true;
            newPath(L, clamp01(L.x / rx), clamp01(L.y / ry), L.vx >= 0 ? 1 : -1, L.vy >= 0 ? 1 : -1);
        }
        if (pausado(cfg)) return;
        L.spin = (L.spin + 120f * dt) % 360f;

        double du = L.a - L.u0, dv = L.b - L.v0;
        double len = Math.sqrt(du * rx * du * rx + dv * ry * dv * ry);
        L.t += vel(cfg) * dt / Math.max(1.0, len);

        if (L.t >= 1.0) {
            // llegó a la esquina
            double cx = fold(L.a), cy = fold(L.b);
            L.x = (float) (cx * rx); L.y = (float) (cy * ry);
            if (cfg.cambiarColor) newColor(L);
            L.ultRebote = now; L.reboteX = true;
            registerCorner(L, cfg, cy < 0.5 ? 1 : 2, cx < 0.5 ? 1 : 2, now);
            newPath(L, cx, cy, cx < 0.5 ? 1 : -1, cy < 0.5 ? 1 : -1);
            return;
        }

        double u = L.u0 + du * L.t, v = L.v0 + dv * L.t;
        L.x = (float) (fold(u) * rx);
        L.y = (float) (fold(v) * ry);

        // rebote en una pared: cambia de color como en el modo normal
        int sx = seg(u, du), sy = seg(v, dv);
        if (sx != L.segX || sy != L.segY) {
            boolean enX = sx != L.segX;
            L.segX = sx; L.segY = sy;
            L.ultRebote = now; L.reboteX = enX;
            if (cfg.cambiarColor) newColor(L);
            if (enX) chispasPared(L, cfg, now, true, L.x < maxX - L.x);
            else chispasPared(L, cfg, now, false, L.y < maxY - L.y);
        }

        double vx = slope(u) * du * rx, vy = slope(v) * dv * ry;
        double d = Math.sqrt(vx * vx + vy * vy);
        if (d > 1e-9) { L.vx = (float) (vx / d); L.vy = (float) (vy / d); }
    }

    // Nuevo recorrido desde (fx, fy) hacia (sx, sy) que termina en una esquina
    void newPath(Logo L, double fx, double fy, int sx, int sy) {
        int[] p = PARES[rnd.nextInt(PARES.length)];
        L.u0 = fx; L.v0 = fy;
        L.a = sx > 0 ? (int) Math.floor(fx) + p[0] : (int) Math.ceil(fx) - p[0];
        L.b = sy > 0 ? (int) Math.floor(fy) + p[1] : (int) Math.ceil(fy) - p[1];
        L.t = 0;
        L.segX = seg(fx, L.a - fx);
        L.segY = seg(fy, L.b - fy);
    }

    static double fold(double u) { double m = u % 2.0; if (m < 0) m += 2.0; return m <= 1.0 ? m : 2.0 - m; }
    static double slope(double u) { double m = u % 2.0; if (m < 0) m += 2.0; return m < 1.0 ? 1.0 : -1.0; }
    static int seg(double u, double d) { return (int) Math.floor(u + (d >= 0 ? 1e-6 : -1e-6)); }
    static double clamp01(double v) { return Math.max(0.0, Math.min(1.0, v)); }

    // ---- MODO CHOQUE: los DVDs rebotan entre ellos (se apaga solo con más de 60) ----
    void chocar(Config cfg) {
        int n = logos.size();
        if (n < 2 || n > 60) return;
        float w = W(cfg), h = H(cfg);
        for (int i = 0; i < n; i++) {
            Logo a = logos.get(i);
            for (int j = i + 1; j < n; j++) {
                Logo b = logos.get(j);
                float dx = b.x - a.x, dy = b.y - a.y;
                float penX = w - Math.abs(dx), penY = h - Math.abs(dy);
                if (penX <= 0 || penY <= 0) continue;   // no se tocan
                if (penX < penY) {
                    float sx = dx >= 0 ? 1 : -1;
                    a.x -= sx * penX / 2; b.x += sx * penX / 2;
                    if ((a.vx - b.vx) * sx > 0) { float t = a.vx; a.vx = b.vx; b.vx = t; }
                } else {
                    float sy = dy >= 0 ? 1 : -1;
                    a.y -= sy * penY / 2; b.y += sy * penY / 2;
                    if ((a.vy - b.vy) * sy > 0) { float t = a.vy; a.vy = b.vy; b.vy = t; }
                }
                if (cfg.cambiarColor) { newColor(a); newColor(b); }
            }
        }
    }

    // Cheat ESQUINA: lanza todos los DVDs en diagonal hacia una esquina
    void aimAtCorner(Config cfg, int w, int h) {
        float maxX = Math.max(0, w - W(cfg)), maxY = Math.max(0, h - H(cfg));
        for (int i = 0, n = logos.size(); i < n; i++) {
            Logo L = logos.get(i);
            L.soloActive = false;
            int c = rnd.nextInt(4);
            float cx = (c % 2 == 0) ? 0 : maxX, cy = (c < 2) ? 0 : maxY;
            float sx = (c % 2 == 0) ? -1 : 1, sy = (c < 2) ? -1 : 1;
            float d = Math.min(maxX, maxY) * (0.3f + rnd.nextFloat() * 0.6f);
            L.x = cx - sx * d; L.y = cy - sy * d;
            L.vx = sx * 0.7071f; L.vy = sy * 0.7071f;
        }
    }

    // ---- EVENTOS (los prende root en el panel): colores, gorrito y explosión en las esquinas ----
    static String eventoAhora() { String e = Estadisticas.evento; return e == null || e.isEmpty() ? null : e; }
    static final int[] COL_NAVIDAD = { Color.rgb(235, 45, 55), Color.rgb(40, 190, 90), Color.WHITE, Color.rgb(255, 205, 60) };
    static final int[] COL_HALLOWEEN = { Color.rgb(255, 135, 20), Color.rgb(160, 80, 235), Color.rgb(150, 235, 60), Color.rgb(255, 205, 40) };
    static final int[] COL_ANIONUEVO = { Color.rgb(255, 205, 60), Color.rgb(215, 222, 235), Color.WHITE, Color.rgb(255, 150, 200), Color.rgb(120, 210, 255) };
    static int[] coloresEvento(String ev) { return "navidad".equals(ev) ? COL_NAVIDAD : "halloween".equals(ev) ? COL_HALLOWEEN : COL_ANIONUEVO; }

    void newColor(Logo L) {
        int c, tries = 0;
        String ev = eventoAhora();
        int[] pal = ev != null ? coloresEvento(ev) : palette;
        do { c = pal[rnd.nextInt(pal.length)]; } while (c == L.color && ++tries < 10);
        L.color = c;
    }

    // Esquinas de esta vez (para la pantalla de ajustes) y récord guardado (no se borra al cerrar)
    static volatile int totalActual;

    static int leerRecord(Context c) { return Estadisticas.record(c); }
    static long leerFechaRecord(Context c) { return c.getSharedPreferences("record", Context.MODE_PRIVATE).getLong("fecha", 0); }

    @Override protected void onDetachedFromWindow() {
        Estadisticas.guardar(getContext());   // al cerrar los DVDs se guarda lo que faltaba
        super.onDetachedFromWindow();
    }

    void registerCorner(Logo L, Config cfg, int v, int h, double now) {
        if (cfg.camaraLenta) lentaHasta = Math.max(lentaHasta, now + 0.45);   // CÁMARA LENTA: después de la esquina, todavía un momento lento
        total++;
        totalActual = total;
        // récord y estadísticas: solo sin trucos (LANZAR, SOLO, TURBO...)
        if (!Cheats.trucoActivo(cfg)) {
            limpio++;
            try { Estadisticas.esquina(getContext(), v, h, limpio); } catch (Exception ignored) { }
            try { revisarEspeciales(L, now); } catch (Exception ignored) { }
        }
        if (v == 1 && h == 1) supIzq++;
        else if (v == 1) supDer++;
        else if (h == 1) infIzq++;
        else infDer++;
        ultima = V[v] + " " + HZ[h];
        L.glowStart = now; L.glowUntil = now + 2.0;
        msgStart = now; msgUntil = now + 2.0; msgColor = L.color;
        explosionEsquina(L, cfg, v, h, now);   // con skin: explosión del metal en la esquina
        if (cfg.sonido && tone != null && now - lastSound > 0.15) {
            lastSound = now;
            String skinSon = cfg.sonidoSkin ? skinActiva() : null;   // con skin (y la opción prendida) suena su metal; si no, el bip
            java.io.File sonCod = cfg.sonidoSkin && Estadisticas.esCodigo(skinCache) ? Estadisticas.sonidoCodigo(getContext(), Estadisticas.codigoDe(skinCache)) : null;
            if (sonCod != null) tocarArchivo(sonCod);   // skin de código con su sonido
            else if (skinSon != null) SonidosSkin.tocar(skinSon);
            else try { tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 180); } catch (Exception ignored) { }
        }
        if (cfg.vibrar) vibrar(now);
        if (cfg.vibrarControl) vibrarControles(now);
    }

    // el sonido de una skin de código (mp3 o wav)
    android.media.MediaPlayer reproductor; String reproductorRuta;
    void tocarArchivo(java.io.File f) {
        try {
            if (reproductor == null || !f.getPath().equals(reproductorRuta)) {
                if (reproductor != null) reproductor.release();
                reproductor = new android.media.MediaPlayer();
                reproductor.setDataSource(f.getPath());
                reproductor.prepare();
                reproductorRuta = f.getPath();
            }
            reproductor.seekTo(0);
            reproductor.start();
        } catch (Exception e) { reproductor = null; reproductorRuta = null; }
    }

    // LOGROS ESPECIALES al tocar una esquina sin trucos (igual que en la PC)
    final java.util.ArrayList<Double> rachaEsquinas = new java.util.ArrayList<>();
    void revisarEspeciales(Logo L, double now) {
        rachaEsquinas.add(now);
        for (int i = rachaEsquinas.size() - 1; i >= 0; i--) if (now - rachaEsquinas.get(i) > 60) rachaEsquinas.remove(i);
        if (rachaEsquinas.size() >= 3) Estadisticas.ganarEspecial(getContext(), 1);          // RACHA: 3 en menos de 1 minuto
        for (int i = 0, n = logos.size(); i < n; i++) {
            Logo o = logos.get(i);
            if (o != L && now - o.lastCorner < 1.0) { Estadisticas.ganarEspecial(getContext(), 0); break; }   // ESQUINA DOBLE
        }
    }

    // Vibra los controles (gamepads) conectados que tengan vibración
    double lastPad = -9999;

    void vibrarControles(double now) {
        if (now - lastPad < 0.15) return;
        lastPad = now;
        int encontrados = 0, vibraron = 0;
        // el control vibra 2 segundos, lo mismo que dura el brillo de la esquina
        android.os.VibrationEffect efecto = android.os.VibrationEffect.createOneShot(2000, android.os.VibrationEffect.DEFAULT_AMPLITUDE);
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice d = android.view.InputDevice.getDevice(id);
            if (d == null) continue;
            int src = d.getSources();
            boolean esControl = (src & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD
                || (src & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK;
            if (!esControl) continue;
            encontrados++;
            try {
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    android.os.VibratorManager vm = d.getVibratorManager();
                    if (vm.getVibratorIds().length > 0) {
                        vm.vibrate(android.os.CombinedVibration.createParallel(efecto));
                        vibraron++;
                    }
                } else {
                    android.os.Vibrator v = d.getVibrator();
                    if (v != null && v.hasVibrator()) { v.vibrate(efecto); vibraron++; }
                }
            } catch (Exception ignored) { }
        }
    }

    // ---------------- dibujo ----------------

    // Reloj para los colores: mientras los DVDs están pausados (pantallazo, CONGELAR o pausa) se detiene,
    // así el arcoíris de cuando tocan esquina (y el brillo y PARPADEO) se quedan quietos.
    // Al despausar se recorre el brillo de cada DVD lo que duró la pausa: sigue donde se quedó.
    double relojCongelado = -1;
    double relojDibujo(Config cfg, double now) {
        if (pausado(cfg)) {
            if (relojCongelado < 0) relojCongelado = now;
            return relojCongelado;
        }
        if (relojCongelado >= 0) {
            double pausa = now - relojCongelado;
            for (Logo L : logos) if (L.glowUntil > relojCongelado) { L.glowStart += pausa; L.glowUntil += pausa; }
            for (Chispa c : chispas) c.nace += pausa;   // las chispas de las skins siguen donde se quedaron
            relojCongelado = -1;
        }
        return now;
    }

    void drawAll(Canvas canvas, Config cfg, double now) {
        now = relojDibujo(cfg, now);
        boolean ligero = logos.size() > LIMITE_MODO_LIGERO;
        boolean girar = disco(cfg);   // el disco gira siempre, también en modo ligero
        float sc = escala(cfg), W = W(cfg), H = H(cfg), pad = PAD * sc;
        // al girar se usa suavizado para que no se vea pixelado
        Paint sp = (ligero && !girar) ? spriteFast : spriteSmooth;
        skinActiva();
        String reboteCod = reboteCodigo();   // REBOTE ÚNICO de la skin de código (se lee una vez por cuadro)
        String eventoCuadro = eventoAhora();

        for (int i = 0, n = logos.size(); i < n; i++) {
            Logo L = logos.get(i);
            // cheat ARCOIRIS: cada DVD va pasando por todos los colores
            // al tocar una esquina se pone arcoíris 2 segundos (lo que dura el brillo)
            boolean arco = Cheats.arcoiris || now < L.glowUntil;
            int col = arco ? palette[(int) ((now * 8 + i * 3) % palette.length)] : L.color;
            String skinAhora = skinActiva();
            if (skinAhora != null) col = Estadisticas.colorSkin(skinAhora);   // con skin: brillo y anillo del color del metal
            // cheat PARPADEO: cada DVD aparece y desaparece (cada uno a su ritmo)
            if (Cheats.parpadeo && ((now * 2.5 + i * 0.37) % 1.0) >= 0.5) { L.hCount = 0; continue; }

            // ESTELA: copias del logo en sus últimas posiciones, cada vez más transparentes
            if ((cfg.estela || Cheats.estela) && n <= 100) {
                int largo = ligero ? 4 : MAX_ESTELA;
                if (now - L.hLast >= 0.035) {
                    L.hLast = now;
                    L.hx[L.hPos] = L.x; L.hy[L.hPos] = L.y;
                    L.hPos = (L.hPos + 1) % MAX_ESTELA;
                    if (L.hCount < MAX_ESTELA) L.hCount++;
                }
                Bitmap ghost = getSprite(col, cfg);
                int cnt = Math.min(largo, L.hCount);
                for (int k = cnt; k >= 1; k--) {
                    int idx = (L.hPos - k + MAX_ESTELA * 2) % MAX_ESTELA;
                    trailPaint.setAlpha((int) (255 * 0.45f * (1f - (k - 1) / (float) largo) * (Cheats.fantasma ? 0.35f : 1f)));
                    drawBmp(canvas, ghost, L.hx[idx], L.hy[idx], girar, L.spin, trailPaint);
                }
            } else L.hCount = 0;

            boolean glowing = now < L.glowUntil;
            int alpha = 255;
            if (glowing) {
                float t = (float) ((now - L.glowStart) / (L.glowUntil - L.glowStart));
                float inten = 1f - t;
                float pulse = (float) (0.6 + 0.4 * Math.sin((now - L.glowStart) * 25));
                if (ligero) {
                    // modo ligero: solo parpadea, sin brillo ni anillo
                    alpha = (int) (255 * (1f - 0.5f * inten * (1f - pulse)));
                } else {
                    // anillo que se expande (como en Windows)
                    float r = 30 * sc + t * (PAD + 40) * sc;
                    ringPaint.setColor(col);
                    ringPaint.setAlpha((int) (220 * inten));
                    ringPaint.setStrokeWidth(5 * sc);
                    float cx = L.x + W / 2, cy = L.y + H / 2;
                    canvas.drawOval(cx - r - W / 3, cy - r * 0.8f - H / 4, cx + r + W / 3, cy + r * 0.8f + H / 4, ringPaint);
                    Bitmap halo = getHalo(col, cfg);
                    sp.setAlpha((int) (255 * Math.min(1f, inten * (0.5f + 0.5f * pulse))));
                    drawBmp(canvas, halo, L.x - pad, L.y - pad, girar, L.spin, sp);
                }
            }
            sp.setAlpha(Cheats.fantasma ? (int) (alpha * 0.35f) : alpha);   // cheat FANTASMA
            if (!"normal".equals(reboteCod)) drawBmpRebote(canvas, getSprite(col, cfg), L.x, L.y, girar, L.spin, sp, L, now, reboteCod);
            else drawBmp(canvas, getSprite(col, cfg), L.x, L.y, girar, L.spin, sp);
            if (eventoCuadro != null && !girar && !ligero) dibujarGorro(canvas, eventoCuadro, L.x, L.y, W, H, sp.getAlpha() / 255f);
        }
        sp.setAlpha(255);
        if (eventoCuadro != null && !ligero && !pausado(cfg)) emitirAmbiente(cfg, eventoCuadro, now);
        dibujarChispas(canvas, cfg, now);
        drawMessage(canvas, cfg, now);
        drawHud(canvas, cfg, now);
        drawCheatMsg(canvas);
        drawLogro(canvas);
    }

    // Aviso de LOGRO estilo consola: píldora oscura abajo al centro con el logo de DVD (o el trofeo).
    // Efecto: sube deslizándose, el icono hace "pop", pasa un brillo por encima y el borde brilla del
    // color del trofeo; luego baja y se desvanece. Si hay un trofeo esperando, sale al terminar.
    final Paint logroP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    final Bitmap[] trofeos = new Bitmap[6];
    static final int[] COLOR_TROFEO = { Color.rgb(0, 191, 255), Color.rgb(225, 140, 70), Color.rgb(205, 215, 230), Color.rgb(255, 205, 60), Color.rgb(130, 235, 255), Estadisticas.VERDE_ALIEN };
    Bitmap caraAlien; long caraDe;   // la cara del alien del aviso secreto (una de las 2, la que te toque)

    Bitmap trofeo(int n) {
        if (n < 1 || n > 5) return null;
        if (trofeos[n] == null) {
            int id = n == 5 ? com.dvd.rebote.R.drawable.trofeo_platino : n == 1 ? com.dvd.rebote.R.drawable.trofeo_bronce : n == 2 ? com.dvd.rebote.R.drawable.trofeo_plata : n == 3 ? com.dvd.rebote.R.drawable.trofeo_oro : com.dvd.rebote.R.drawable.trofeo_diamante;
            try { trofeos[n] = android.graphics.BitmapFactory.decodeResource(getResources(), id); } catch (Exception e) { }
        }
        return trofeos[n];
    }

    // ---- CONFETI de los trofeos: papelitos que giran y destellos, del color del trofeo (~3.6 s) ----
    long confetiDe, confetiNanos, confetiUltimo;
    int confetiN, confetiTrofeo;
    float[] cfX, cfY, cfVx, cfVy, cfRot, cfVr, cfTam, cfFase;
    int[] cfCol; boolean[] cfEst;
    final Paint confetiP = new Paint(Paint.ANTI_ALIAS_FLAG);

    void lanzarConfeti(long deAviso, int tro, float ox, float oy, float ancho) {
        confetiDe = deAviso; confetiTrofeo = tro;
        confetiNanos = confetiUltimo = System.nanoTime();
        int[][] paletas = {
            { Color.rgb(225, 140, 70), Color.rgb(255, 190, 130), Color.rgb(160, 90, 40), Color.WHITE },
            { Color.rgb(205, 215, 230), Color.rgb(160, 200, 240), Color.rgb(240, 245, 255), Color.WHITE },
            { Color.rgb(255, 205, 60), Color.rgb(255, 235, 140), Color.rgb(230, 160, 20), Color.WHITE, Color.rgb(0, 191, 255) },
            { Color.rgb(130, 235, 255), Color.rgb(200, 250, 255), Color.rgb(60, 170, 240), Color.WHITE, Color.rgb(190, 140, 255), Color.rgb(255, 205, 60) },
            { Color.rgb(110, 235, 90), Color.rgb(190, 255, 160), Color.rgb(40, 170, 50), Color.WHITE, Color.rgb(170, 120, 255) } };
        int[] cols = paletas[tro - 1];
        int n = tro >= 4 ? 230 : tro == 3 ? 160 : tro == 2 ? 110 : 80;
        confetiN = n;
        cfX = new float[n]; cfY = new float[n]; cfVx = new float[n]; cfVy = new float[n]; cfRot = new float[n]; cfVr = new float[n];
        cfTam = new float[n]; cfFase = new float[n]; cfCol = new int[n]; cfEst = new boolean[n];
        float d = density;
        for (int i = 0; i < n; i++) {
            double ang = -Math.PI / 2 + (rnd.nextDouble() - 0.5) * Math.PI * 1.25;
            double vel = (260 + rnd.nextDouble() * 420) * d;
            cfX[i] = ox + (rnd.nextFloat() - 0.5f) * ancho * 0.8f; cfY[i] = oy;
            cfVx[i] = (float) (Math.cos(ang) * vel); cfVy[i] = (float) (Math.sin(ang) * vel);
            cfRot[i] = rnd.nextFloat() * 360; cfVr[i] = (rnd.nextFloat() - 0.5f) * 720;
            cfTam[i] = (4 + rnd.nextFloat() * 5) * d; cfFase[i] = rnd.nextFloat() * 6.28f;
            cfCol[i] = cols[rnd.nextInt(cols.length)]; cfEst[i] = rnd.nextFloat() < 0.22f;
        }
    }

    void dibujarConfeti(Canvas c, long ahoraN) {
        if (confetiN == 0) return;
        float t = (ahoraN - confetiNanos) / 1e9f;
        if (t > 3.6f) { confetiN = 0; return; }
        float dt = Math.min(0.05f, (ahoraN - confetiUltimo) / 1e9f);
        confetiUltimo = ahoraN;
        float d = density;
        float alfa = t < 2.9f ? 1f : (3.6f - t) / 0.7f;
        // ORO: flash de luz al principio
        float dFl = confetiTrofeo >= 4 ? 0.9f : 0.6f;   // ORO y DIAMANTE
        if (confetiTrofeo >= 3 && t < dFl && confetiN > 0) {
            float k = 1 - t / dFl, rad = (80 + t * (confetiTrofeo == 4 ? 850 : 600)) * d;
            float fx = getWidth() / 2f, fy = getHeight() - 102 * d;
            confetiP.setShader(new android.graphics.RadialGradient(fx, fy, rad, confetiTrofeo == 4 ? Color.argb((int) (190 * k), 200, 250, 255) : Color.argb((int) (170 * k), 255, 230, 140), confetiTrofeo == 4 ? Color.argb(0, 120, 220, 255) : Color.argb(0, 255, 210, 80), android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(fx, fy, rad, confetiP);
            confetiP.setShader(null);
        }
        for (int i = 0; i < confetiN; i++) {
            cfVy[i] += 600 * d * dt;
            cfVx[i] *= (float) Math.pow(0.35, dt); cfVy[i] *= (float) Math.pow(0.6, dt);
            cfX[i] += cfVx[i] * dt; cfY[i] += cfVy[i] * dt; cfRot[i] += cfVr[i] * dt;
            if (cfY[i] > getHeight() + 30) continue;
            confetiP.setColor(cfCol[i]);
            if (cfEst[i]) {
                float br = 0.5f + 0.5f * (float) Math.sin(t * 14 + cfFase[i]);
                confetiP.setAlpha((int) (255 * alfa * (0.4f + 0.6f * br)));
                estrella(c, cfX[i], cfY[i], cfTam[i] * (0.8f + br * 0.8f), confetiP);
            } else {
                float esc = Math.abs((float) Math.cos(Math.toRadians(cfRot[i] + cfFase[i] * 40)));
                confetiP.setAlpha((int) (255 * alfa));
                c.save(); c.translate(cfX[i], cfY[i]); c.rotate(cfRot[i]);
                float hh = cfTam[i] * 0.3f * (0.25f + esc);
                c.drawRect(-cfTam[i] / 2, -hh, cfTam[i] / 2, hh, confetiP);
                c.restore();
            }
        }
    }

    // destello de 4 puntas
    static void estrella(Canvas c, float x, float y, float r, Paint p) {
        Path s = new Path();
        for (int i = 0; i < 8; i++) {
            double ang = i * Math.PI / 4;
            float rr = i % 2 == 0 ? r : r * 0.28f;
            float px = x + (float) (Math.cos(ang) * rr), py = y + (float) (Math.sin(ang) * rr);
            if (i == 0) s.moveTo(px, py); else s.lineTo(px, py);
        }
        s.close();
        c.drawPath(s, p);
    }

    long especialDe; int trofeosTienes;
    static final int[] COLOR_PEDAZO = { Color.rgb(235, 140, 60), Color.rgb(215, 225, 245), Color.rgb(255, 205, 50), Color.rgb(120, 230, 255) };

    // círculo ESPECIAL estilo consola: el aro tiene 3 pedazos, uno por trofeo (se prenden los que tienes)
    // (1.º bronce, 2.º plata, 3.º oro; con el de oro se prende también el 4.º). Los apagados, plateados.
    void circuloEspecial(Canvas c, float cx, float cy, float R, int A, int trofeos, float t, int nuevo) { circuloEspecial(c, cx, cy, R, A, trofeos, t, nuevo, null); }
    // platino != null: los 4 pedazos prendidos EN VERDE (parpadean al aparecer) y el trofeo de platino en la esfera
    void circuloEspecial(Canvas c, float cx, float cy, float R, int A, int trofeos, float t, int nuevo, Bitmap platino) {
        float d = density;
        logroP.setShader(null); logroP.setColorFilter(null); logroP.setStyle(Paint.Style.FILL);
        logroP.setColor(Color.rgb(28, 28, 32)); logroP.setAlpha(A); c.drawCircle(cx, cy, R, logroP);
        float ra = R - 3 * d, grueso = ra * 2 * 0.17f;
        RectF medio = new RectF(cx - ra + grueso / 2, cy - ra + grueso / 2, cx + ra - grueso / 2, cy + ra - grueso / 2);
        int prendidos = platino != null ? 4 : Math.min(4, trofeos);
        logroP.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 4; i++) {
            float ini = 225 + i * 90 + 6, barrido = 90 - 12;   // 4 pedazos, uno por trofeo
            boolean esNuevo = platino != null || i == nuevo - 1;   // con el platino parpadean los 4
            boolean on = i < prendidos && !(esNuevo && t < 1.6f && Math.sin(t * 18) < 0);   // el nuevo prende y apaga al principio
            if (on) {
                float br = esNuevo && t < 2.5f ? 1.6f : 0.7f + 0.3f * (float) Math.sin(t * 4 + i);
                logroP.setStrokeWidth(grueso + 6 * d); logroP.setColor((platino != null ? Estadisticas.VERDE_ALIEN : COLOR_PEDAZO[i])); logroP.setAlpha((int) (A * 0.43f * br));
                c.drawArc(medio, ini, barrido, false, logroP);
                logroP.setStrokeWidth(grueso); logroP.setColor((platino != null ? Estadisticas.VERDE_ALIEN : COLOR_PEDAZO[i])); logroP.setAlpha(A);
                c.drawArc(medio, ini, barrido, false, logroP);
                logroP.setStrokeWidth(grueso * 0.3f); logroP.setColor(Color.WHITE); logroP.setAlpha((int) (A * 0.63f));
                RectF afuera = new RectF(medio); afuera.inset(-grueso * 0.2f, -grueso * 0.2f);
                c.drawArc(afuera, ini + 6, barrido - 12, false, logroP);
            } else {
                logroP.setStrokeWidth(grueso); logroP.setColor(Color.rgb(150, 150, 158)); logroP.setAlpha(A);
                c.drawArc(medio, ini, barrido, false, logroP);
            }
        }
        logroP.setStyle(Paint.Style.FILL);
        float rh = ra * 0.66f;
        logroP.setColor(Color.rgb(40, 40, 46)); logroP.setAlpha(A); c.drawCircle(cx, cy, rh, logroP);
        float re = rh - 2 * d;
        logroP.setShader(new android.graphics.RadialGradient(cx - re * 0.24f, cy - re * 0.36f, re * 1.3f, Color.rgb(250, 250, 252), Color.rgb(150, 152, 160), android.graphics.Shader.TileMode.CLAMP));
        logroP.setAlpha(A); c.drawCircle(cx, cy, re, logroP);
        logroP.setShader(null);
        if (platino != null) { logroP.setAlpha(A); c.drawBitmap(platino, null, new RectF(cx - re + 2 * d, cy - re + 2 * d, cx + re - 2 * d, cy + re - 2 * d), logroP); return; }
        Bitmap logo = mascaraLogo();
        if (logo != null) {
            float k = Math.min(re * 2 * 0.86f / logo.getWidth(), re * 2 * 0.62f / logo.getHeight());
            float lw = logo.getWidth() * k, lh = logo.getHeight() * k;
            logroP.setColorFilter(new android.graphics.PorterDuffColorFilter(Color.rgb(0, 150, 220), PorterDuff.Mode.SRC_IN));
            logroP.setAlpha(A);
            c.drawBitmap(logo, null, new RectF(cx - lw / 2, cy - lh / 2, cx + lw / 2, cy + lh / 2), logroP);
            logroP.setColorFilter(null);
        }
    }

    void drawLogro(Canvas c) {
        long ahoraN = System.nanoTime();
        // el trofeo que estaba esperando sale cuando ya terminó el aviso anterior
        if (Cheats.trofeoPendiente > 0 && ahoraN >= Cheats.trofeoDesde
                && (Cheats.logroNanos == 0 || (ahoraN - Cheats.logroNanos) / 1e9f > 5.2f)) {
            int n = Cheats.trofeoPendiente;
            Cheats.trofeoPendiente = 0;
            Estadisticas.trofeo(n, false);
        }
        // PLATINO alien: después del aviso de antes (el del diamante o el del logro secreto)
        if (Cheats.platinoPendiente && Cheats.trofeoPendiente == 0
                && (Cheats.logroNanos == 0 || (ahoraN - Cheats.logroNanos) / 1e9f > 5.2f)) {
            Cheats.platinoPendiente = false;
            Estadisticas.trofeo(5, false);
        }
        dibujarConfeti(c, ahoraN);
        long t0 = Cheats.logroNanos;
        if (t0 == 0) return;
        float t = (ahoraN - t0) / 1e9f;
        if (t > 5.2f || t < 0) return;
        final float ENTRA = 0.45f, SALE = 4.6f, FIN = 5.2f;
        float d = density;
        float alfa, dy;
        if (t < ENTRA) { float k = 1 - (float) Math.pow(1 - t / ENTRA, 3); alfa = k; dy = 40 * d * (1 - k); }
        else if (t < SALE) { alfa = 1; dy = 0; }
        else { float k = (t - SALE) / (FIN - SALE); alfa = 1 - k; dy = 24 * d * k * k; }
        int A = (int) (245 * Math.max(0f, Math.min(1f, alfa)));
        int tro = Cheats.logroTrofeo;
        // ¿ya tienes al menos un trofeo? -> el círculo sale estilo consola (se revisa una vez por aviso)
        if (especialDe != t0) {
            especialDe = t0;
            trofeosTienes = 0;
            try { int g = Estadisticas.ganados(getContext()); for (int n : Estadisticas.LOGROS_PARA_TROFEO) if (g >= n) trofeosTienes++; } catch (Exception ex) { trofeosTienes = 0; }
        }
        boolean secreto = Cheats.logroSecreto && tro == 0;
        boolean secretoNE = secreto && Estadisticas.NOESCAPE_ID.equals(Cheats.secretoId);
        boolean secretoCod = secreto && Estadisticas.esCodigo(Cheats.secretoId);   // logro de un código de la Tienda
        int ac = secretoCod ? Estadisticas.ORO_CODIGO : secretoNE ? Estadisticas.ROJO_NOESCAPE : secreto ? Estadisticas.VERDE_ALIEN : COLOR_TROFEO[Math.max(0, Math.min(5, tro))];
        float h = 64 * d, w = Math.min(getWidth() * 0.92f, 340 * d);
        float x0 = (getWidth() - w) / 2f, y0 = getHeight() - h - 70 * d + dy;
        RectF r = new RectF(x0, y0, x0 + w, y0 + h);
        logroP.setColorFilter(null);
        logroP.setStyle(Paint.Style.FILL);
        // fondo y reflejo de color a la izquierda
        logroP.setShader(new android.graphics.LinearGradient(0, y0, 0, y0 + h, Color.rgb(70, 70, 78), Color.rgb(30, 30, 34), android.graphics.Shader.TileMode.CLAMP));
        logroP.setAlpha(A);
        c.drawRoundRect(r, h / 2, h / 2, logroP);
        logroP.setShader(new android.graphics.LinearGradient(x0, 0, x0 + w * 0.6f, 0, Color.argb(70, Color.red(ac), Color.green(ac), Color.blue(ac)), Color.argb(0, Color.red(ac), Color.green(ac), Color.blue(ac)), android.graphics.Shader.TileMode.CLAMP));
        logroP.setAlpha(A);
        c.drawRoundRect(r, h / 2, h / 2, logroP);
        // BRILLO que cruza la píldora (entre 0.55 y 1.35 s)
        float sb = (t - 0.55f) / 0.8f;
        if (sb > 0 && sb < 1) {
            float bx = x0 - 90 * d + sb * (w + 180 * d);
            c.save();
            Path clip = new Path(); clip.addRoundRect(r, h / 2, h / 2, Path.Direction.CW);
            c.clipPath(clip);
            c.rotate(20, bx, y0 + h / 2);
            logroP.setShader(new android.graphics.LinearGradient(bx - 22 * d, 0, bx + 22 * d, 0,
                new int[] { Color.argb(0, 255, 255, 255), Color.argb(110, 255, 255, 255), Color.argb(0, 255, 255, 255) }, null, android.graphics.Shader.TileMode.CLAMP));
            logroP.setAlpha(A);
            c.drawRect(bx - 22 * d, y0 - h, bx + 22 * d, y0 + 2 * h, logroP);
            c.restore();
        }
        logroP.setShader(null);
        // borde que brilla (fuerte al aparecer y luego "respira")
        float pulso = t < 1.2f ? 1 - t / 1.2f * 0.5f : 0.5f + 0.2f * (float) Math.sin(t * 4);
        logroP.setStyle(Paint.Style.STROKE); logroP.setStrokeWidth(2f * d);
        logroP.setColor(ac); logroP.setAlpha((int) (A * Math.max(0f, Math.min(1f, pulso))));
        c.drawRoundRect(r, h / 2, h / 2, logroP);
        logroP.setStyle(Paint.Style.FILL);

        float cxI = x0 + h / 2, cyI = y0 + h / 2;
        if (tro > 0) {
            // CONFETI: sale cuando el aviso ya casi llegó (una vez por aviso)
            if (confetiDe != t0 && t > 0.25f) lanzarConfeti(t0, tro, x0 + w / 2, getHeight() - h / 2 - 70 * d, w);
            c.save();
            Path pil = new Path(); pil.addRoundRect(r, h / 2, h / 2, Path.Direction.CW);
            c.clipPath(pil);
            // RAYOS de luz que giran detrás del trofeo
            int nr = tro >= 4 ? 20 : tro == 3 ? 16 : 12;
            logroP.setColor(ac); logroP.setAlpha((int) (A * (tro >= 3 ? 0.35f : 0.24f)));
            Path rayo = new Path();
            rayo.moveTo(0, 0); rayo.lineTo(150 * d, -9 * d); rayo.lineTo(150 * d, 9 * d); rayo.close();
            for (int i = 0; i < nr; i++) {
                c.save(); c.translate(cxI, cyI); c.rotate(t * 35 + i * 360f / nr);
                c.drawPath(rayo, logroP);
                c.restore();
            }
            // BRILLITOS que parpadean por la píldora
            float[][] pos = { { .27f, .2f }, { .44f, .78f }, { .62f, .18f }, { .77f, .74f }, { .9f, .3f }, { .53f, .46f } };
            for (int i = 0; i < pos.length; i++) {
                float br = 0.5f + 0.5f * (float) Math.sin(t * 6 + i * 1.7f);
                logroP.setColor(i % 2 == 0 ? Color.WHITE : ac); logroP.setAlpha((int) (A * 0.86f * br));
                estrella(c, x0 + w * pos[i][0], y0 + h * pos[i][1], (2.5f + br * 4) * d, logroP);
            }
            c.restore();
        }

        // icono con "pop" (crece de más y regresa) y resplandor detrás
        float pt = Math.max(0f, Math.min(1f, (t - 0.12f) / 0.5f));
        float esc = pt < 0.6f ? 0.55f + pt / 0.6f * 0.6f : 1.15f - (pt - 0.6f) / 0.4f * 0.15f;
        float cx = x0 + h / 2, cy = y0 + h / 2, R = h / 2 - 6 * d;
        c.save();
        c.scale(esc, esc, cx, cy);
        logroP.setShader(new android.graphics.RadialGradient(cx, cy, R + 10 * d,
            Color.argb((int) (150 * Math.max(0.3f, pulso)), Color.red(ac), Color.green(ac), Color.blue(ac)), Color.argb(0, Color.red(ac), Color.green(ac), Color.blue(ac)), android.graphics.Shader.TileMode.CLAMP));
        logroP.setAlpha(A); c.drawCircle(cx, cy, R + 10 * d, logroP);
        logroP.setShader(null);
        // TROFEO: el aro estilo consola con un pedazo prendido por cada trofeo que tienes (el nuevo parpadea)
        if (secreto) {
            // la cara del alien en un círculo con aro verde
            if (caraDe != t0 && secretoCod) { caraDe = t0; try { caraAlien = android.graphics.BitmapFactory.decodeFile(Estadisticas.logroCodigo(getContext(), Estadisticas.codigoDe(Cheats.secretoId)).getPath()); } catch (Exception ex) { caraAlien = null; } }
            if (caraDe != t0) { caraDe = t0; try { caraAlien = android.graphics.BitmapFactory.decodeResource(getResources(), secretoNE ? com.dvd.rebote.R.drawable.noescape : rnd.nextBoolean() ? com.dvd.rebote.R.drawable.alien1 : com.dvd.rebote.R.drawable.alien2); } catch (Exception ex) { caraAlien = null; } }
            logroP.setColor(Color.rgb(28, 28, 32)); logroP.setAlpha(A); c.drawCircle(cx, cy, R, logroP);
            if (caraAlien != null) {
                c.save();
                Path cl = new Path(); cl.addCircle(cx, cy, R - 3 * d, Path.Direction.CW);
                c.clipPath(cl);
                logroP.setAlpha(A);
                c.drawBitmap(caraAlien, null, new RectF(cx - R, cy - R, cx + R, cy + R), logroP);
                c.restore();
            }
            logroP.setStyle(Paint.Style.STROKE); logroP.setStrokeWidth(3 * d); logroP.setColor(ac); logroP.setAlpha(A);
            c.drawCircle(cx, cy, R - 1.5f * d, logroP);
            logroP.setStyle(Paint.Style.FILL);
        } else if (tro == 5) {
            circuloEspecial(c, cx, cy, R, A, 4, t, 5, trofeo(5));   // aro estilo consola, los 4 en verde y el trofeo en medio
        } else if (tro > 0) {
            circuloEspecial(c, cx, cy, R, A, Math.max(tro, trofeosTienes), t, tro);
        } else {
            // aro plateado, centro oscuro y el logo de DVD en azul
            logroP.setShader(new android.graphics.LinearGradient(cx - R, cy - R, cx + R, cy + R, Color.rgb(240, 240, 245), Color.rgb(120, 120, 128), android.graphics.Shader.TileMode.CLAMP));
            logroP.setAlpha(A); c.drawCircle(cx, cy, R, logroP);
            logroP.setShader(new android.graphics.LinearGradient(0, cy - R, 0, cy + R, Color.rgb(60, 60, 66), Color.rgb(18, 18, 22), android.graphics.Shader.TileMode.CLAMP));
            logroP.setAlpha(A); c.drawCircle(cx, cy, R - 4 * d, logroP);
            logroP.setShader(null);
            Bitmap logo = mascaraLogo();
            if (logo != null) {
                float ri = R - 4 * d;
                float k = Math.min(ri * 2 * 0.78f / logo.getWidth(), ri * 2 * 0.6f / logo.getHeight());
                float lw = logo.getWidth() * k, lh = logo.getHeight() * k;
                logroP.setColorFilter(new android.graphics.PorterDuffColorFilter(Color.rgb(0, 191, 255), PorterDuff.Mode.SRC_IN));
                logroP.setAlpha(A);
                c.drawBitmap(logo, null, new RectF(cx - lw / 2, cy - lh / 2, cx + lw / 2, cy + lh / 2), logroP);
                logroP.setColorFilter(null);
            }
        }
        c.restore();
        // textos
        float tx = x0 + h + 4 * d, maxW = x0 + w - tx - h / 3;
        String titulo = tro == 5 ? (IdiomaCel.ingles ? "Platinum trophy unlocked!" : "¡Trofeo de platino desbloqueado!")
            : tro == 0 ? IdiomaCel.T("Logro desbloqueado") : IdiomaCel.ingles ? new String[] { "Bronze", "Silver", "Gold", "Diamond" }[tro - 1] + " trophy unlocked!" : "¡Trofeo de " + Estadisticas.METALES[tro - 1] + " desbloqueado!";
        logroP.setTypeface(tro == 0 ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD); logroP.setTextAlign(Paint.Align.LEFT);
        logroP.setTextSize(16 * d); logroP.setColor(tro == 0 ? Color.WHITE : ac); logroP.setAlpha(A);
        String t1 = titulo;
        while (t1.length() > 3 && logroP.measureText(t1) > maxW) t1 = t1.substring(0, t1.length() - 2) + "…";
        c.drawText(t1, tx, y0 + h * 0.44f, logroP);
        logroP.setTypeface(Typeface.DEFAULT);
        logroP.setTextSize(13.5f * d); logroP.setColor(Color.rgb(215, 215, 220)); logroP.setAlpha(A);
        String s = IdiomaCel.T(Cheats.logroTexto);
        while (s.length() > 3 && logroP.measureText(s) > maxW) s = s.substring(0, s.length() - 2) + "…";
        c.drawText(s, tx, y0 + h * 0.78f, logroP);
    }

    // Aviso "CHEAT: ..." arriba al centro durante 2.5 s
    void drawCheatMsg(Canvas c) {
        long t0 = Cheats.msgNanos;
        if (t0 == 0) return;
        float t = (System.nanoTime() - t0) / 2.5e9f;
        if (t >= 1f) return;
        int a = (int) (255 * Math.min(1f, (1f - t) * 3f));
        String s = Cheats.msg;
        textPaint.setTypeface(black);
        textPaint.setTextAlign(Paint.Align.CENTER);
        float size = 30 * unidad;
        textPaint.setTextSize(size);
        float tw = textPaint.measureText(s);
        if (tw > getWidth() * 0.92f) { size *= getWidth() * 0.92f / tw; textPaint.setTextSize(size); }
        float x = getWidth() / 2f, y = 60 * density;
        textPaint.setStyle(Paint.Style.STROKE);
        textPaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setStrokeWidth(size * 0.4f);
        textPaint.setColor(Color.rgb(255, 200, 0)); textPaint.setAlpha(90 * a / 255);
        c.drawText(s, x, y, textPaint);
        textPaint.setStrokeWidth(size * 0.14f);
        textPaint.setColor(Color.BLACK); textPaint.setAlpha(220 * a / 255);
        c.drawText(s, x, y, textPaint);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(Color.rgb(255, 230, 80)); textPaint.setAlpha(a);
        c.drawText(s, x, y, textPaint);
    }

    static void drawBmp(Canvas c, Bitmap b, float x, float y, boolean rotate, float angle, Paint p) {
        if (rotate) {
            c.save();
            c.rotate(angle, x + b.getWidth() / 2f, y + b.getHeight() / 2f);
            c.drawBitmap(b, x, y, p);
            c.restore();
        } else {
            c.drawBitmap(b, x, y, p);
        }
    }

    void checkCache(Config cfg) {
        long modImg = cfg.logoImagen ? Config.archivoImagen(getContext()).lastModified() : 0;
        skinActiva();   // (refresca la skin elegida)
        String key = cfg.estilo + "|" + escala(cfg) + "|" + cfg.logoTexto + "|" + cfg.logoImagen + "|" + modImg + "|" + Cheats.troll + "|" + (Estadisticas.esCodigo(skinCache) ? skinCache : "")
            + (reloj(cfg) ? "|" + horaReloj() : "");   // el reloj se vuelve a dibujar cada segundo
        if (key.equals(cacheKey) && sprites.size() + halos.size() < 120) return;
        cacheKey = key;
        clearCache();
        cargarImagen(cfg);
    }

    // ---- Logo personalizado: imagen ----
    Bitmap imagenLogo;

    void cargarImagen(Config cfg) {
        if (imagenLogo != null) { imagenLogo.recycle(); imagenLogo = null; }
        // código secreto TROLL: el DVD se vuelve la imagen troll (viene dentro de la app)
        if (Cheats.troll) {
            try { imagenLogo = android.graphics.BitmapFactory.decodeResource(getResources(), R.drawable.troll); }
            catch (Exception ignored) { imagenLogo = null; }
            return;
        }
        // skin de un CÓDIGO de la Tienda: su foto es el DVD
        if (Estadisticas.esCodigo(skinCache)) {
            try { imagenLogo = android.graphics.BitmapFactory.decodeFile(Estadisticas.skinCodigo(getContext(), Estadisticas.codigoDe(skinCache)).getPath()); }
            catch (Exception ignored) { imagenLogo = null; }
            if (imagenLogo != null) return;
        }
        if (!cfg.logoImagen) return;
        try { imagenLogo = android.graphics.BitmapFactory.decodeFile(Config.archivoImagen(getContext()).getPath()); }
        catch (Exception ignored) { imagenLogo = null; }
    }

    boolean usaImagen() { return imagenLogo != null; }

    // dónde va la imagen dentro de la caja del logo, sin deformarla
    RectF rectImagen(Config cfg) {
        float bw = baseW(cfg), bh = baseH(cfg);
        float k = Math.min(bw / imagenLogo.getWidth(), bh / imagenLogo.getHeight());
        float w = imagenLogo.getWidth() * k, h = imagenLogo.getHeight() * k;
        return new RectF((bw - w) / 2, (bh - h) / 2, (bw + w) / 2, (bh + h) / 2);
    }

    static String textoLogo(Config cfg) {
        return (cfg.logoTexto == null || cfg.logoTexto.trim().isEmpty()) ? "DVD" : cfg.logoTexto;
    }

    void clearCache() {
        for (Bitmap b : sprites.values()) b.recycle();
        for (Bitmap b : halos.values()) b.recycle();
        sprites.clear(); halos.clear();
        if (preSprite != null) { preSprite.recycle(); preHaloColor.recycle(); preHaloBlanco.recycle(); preSprite = null; }
    }

    // ---- Logo de la imagen: se prepara UNA vez en blanco (al tamaño de pantalla) y luego solo se tiñe ----
    // Antes se redibujaba por cada color nuevo y con el arcoíris de las esquinas se trababa.
    Bitmap preSprite, preHaloColor, preHaloBlanco;

    boolean usaMascara(Config cfg) { return !usaImagen() && !disco(cfg) && !reloj(cfg) && "DVD".equals(textoLogo(cfg)) && mascaraLogo() != null; }

    void prepararMascara(Config cfg) {
        if (preSprite != null) return;
        Bitmap m = mascaraLogo();
        float sc = escala(cfg);
        RectF r = rectMascara(m);
        Paint pm = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        preSprite = Bitmap.createBitmap(Math.max(1, (int) Math.ceil(W(cfg)) + 1), Math.max(1, (int) Math.ceil(H(cfg)) + 1), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(preSprite);
        c.scale(sc, sc);
        c.drawBitmap(m, null, r, pm);
        int hw = (int) Math.ceil((baseW(cfg) + PAD * 2) * sc), hh = (int) Math.ceil((baseH(cfg) + PAD * 2) * sc);
        preHaloColor = Bitmap.createBitmap(hw, hh, Bitmap.Config.ARGB_8888);
        preHaloBlanco = Bitmap.createBitmap(hw, hh, Bitmap.Config.ARGB_8888);
        for (int capa = 0; capa < 2; capa++) {
            Canvas hc = new Canvas(capa == 0 ? preHaloColor : preHaloBlanco);
            hc.scale(sc, sc);
            hc.translate(PAD, PAD);
            pm.setAlpha(18);
            for (int anillo = capa == 0 ? 6 : 3; anillo >= (capa == 0 ? 4 : 1); anillo--) {
                float radio = anillo * 7f;
                for (int k = 0; k < 16; k++) {
                    double a = k * Math.PI / 8;
                    RectF rr = new RectF(r); rr.offset((float) (Math.cos(a) * radio), (float) (Math.sin(a) * radio));
                    hc.drawBitmap(m, null, rr, pm);
                }
            }
            if (capa == 1) { pm.setAlpha(150); hc.drawBitmap(m, null, r, pm); }
        }
    }

    // copia algo ya preparado pintándolo de un color (casi instantáneo)
    static Bitmap tenir(Bitmap src, int color) {
        Bitmap b = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setColorFilter(new android.graphics.PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
        new Canvas(b).drawBitmap(src, 0, 0, p);
        return b;
    }

    // ---- EFECTOS DE SKIN: chispas del metal al rebotar y una explosión distinta por metal en las esquinas ----
    //  bronce: lluvia de chispas · plata: ondas de choque · oro: monedas que caen · diamante: astillas de cristal y estrellas.
    // Igual que en la PC (DvdRebote.cs). Solo con skin y fuera del modo ligero.
    static class Chispa { float x, y, vx, vy, tam, rot, vrot; double nace, vida; int tipo, col; }
    // tipos: 0 chispa (rayita) · 1 moneda · 2 astilla de cristal · 3 estrella · 4 onda (aro) · 5 destello
    final java.util.ArrayList<Chispa> chispas = new java.util.ArrayList<>();
    static final int MAX_CHISPAS = 400;
    final Paint pChispa = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path pathChispa = new Path();

    // con skin de CÓDIGO sí hay efectos aunque sea una imagen (el efecto y el color los eligió quien creó el código)
    String skinEfectos() {
        if (logos.size() > LIMITE_MODO_LIGERO) return null;
        String s = skinActiva();
        return Estadisticas.esCodigo(skinCache) ? skinCache : s;
    }
    static String efectoCodigo(String skin) { return Estadisticas.esCodigo(skin) ? Estadisticas.infoGuardada(Estadisticas.codigoDe(skin))[3] : null; }
    String reboteCodigo() { return Estadisticas.esCodigo(skinCache) ? Estadisticas.infoGuardada(Estadisticas.codigoDe(skinCache))[4] : "normal"; }

    // REBOTE ÚNICO: el DVD se aplasta, gira, brinca o tiembla justo después de pegar en una pared (igual que la PC)
    void drawBmpRebote(Canvas c, Bitmap b, float x, float y, boolean rotate, float angle, Paint p, Logo L, double now, String estilo) {
        double t = now - L.ultRebote;
        float sx = 1, sy = 1, ang = rotate ? angle : 0;
        boolean cambia = false;
        switch (estilo) {
            case "aplastar": if (t < 0.28) { float k = (float) Math.sin(Math.PI * t / 0.28); if (L.reboteX) { sx = 1 - 0.3f * k; sy = 1 + 0.16f * k; } else { sy = 1 - 0.3f * k; sx = 1 + 0.16f * k; } cambia = true; } break;
            case "girar": if (t < 0.45) { ang += 360f * (float) (1 - Math.pow(1 - t / 0.45, 3)); cambia = true; } break;
            case "brinco": if (t < 0.3) { float k = (float) Math.sin(Math.PI * t / 0.3); sx = sy = 1 + 0.22f * k; cambia = true; } break;
            case "gelatina": if (t < 0.7) { float k = (float) (Math.sin(t * 28) * Math.exp(-t * 6)); sx = 1 + 0.18f * k; sy = 1 - 0.18f * k; cambia = true; } break;
        }
        if (!cambia) { drawBmp(c, b, x, y, rotate, angle, p); return; }
        float cx = x + b.getWidth() / 2f, cy = y + b.getHeight() / 2f;
        c.save();
        c.rotate(ang, cx, cy);
        c.scale(sx, sy, cx, cy);
        c.drawBitmap(b, x, y, p);
        c.restore();
    }

    static int[] coloresChispa(String skin) {
        if ("bronce".equals(skin)) return new int[] { Color.rgb(255, 205, 150), Color.rgb(235, 140, 70), Color.rgb(255, 238, 205) };
        if ("plata".equals(skin)) return new int[] { Color.WHITE, Color.rgb(205, 215, 230), Color.rgb(170, 182, 205) };
        if ("oro".equals(skin)) return new int[] { Color.rgb(255, 238, 150), Color.rgb(255, 200, 50), Color.rgb(255, 252, 220) };
        if ("neon".equals(skin)) return new int[] { Color.rgb(255, 70, 210), Color.rgb(60, 230, 255), Color.rgb(255, 220, 250) };
        if ("fuego".equals(skin)) return new int[] { Color.rgb(255, 200, 40), Color.rgb(255, 110, 20), Color.rgb(255, 245, 190), Color.rgb(230, 40, 10) };
        if ("arcoiris".equals(skin)) return new int[] { Color.rgb(255, 70, 70), Color.rgb(255, 170, 40), Color.rgb(255, 240, 60), Color.rgb(90, 230, 110), Color.rgb(60, 170, 255), Color.rgb(180, 110, 255) };
        if ("holograma".equals(skin)) return new int[] { Color.rgb(200, 255, 240), Color.rgb(220, 190, 255), Color.rgb(190, 230, 255), Color.WHITE };
        if (Estadisticas.esCodigo(skin)) {   // skin de código: el color que se eligió en el panel
            int c0 = Estadisticas.colorCodigo(Estadisticas.codigoDe(skin));
            return new int[] { c0, Color.rgb(Math.min(255, Color.red(c0) + 80), Math.min(255, Color.green(c0) + 80), Math.min(255, Color.blue(c0) + 80)), Color.WHITE };
        }
        if ("noescape".equals(skin)) return new int[] { Color.rgb(255, 40, 40), Color.rgb(0, 229, 255), Color.WHITE, Color.rgb(255, 120, 120) };
        if ("alien".equals(skin)) return new int[] { Color.rgb(120, 255, 90), Color.rgb(60, 220, 60), Color.rgb(210, 255, 180), Color.rgb(170, 120, 255) };
        return new int[] { Color.rgb(205, 248, 255), Color.rgb(130, 235, 255), Color.WHITE };
    }

    // qué tipo de chispa suelta cada skin (igual que en la PC)
    static int tipoChispa(String skin, int i, boolean esquina) {
        String ef = efectoCodigo(skin);
        if (ef != null) switch (ef) {   // skin de código: según el efecto elegido
            case "estrellas": return 3;
            case "cristal": return i % 3 == 0 ? 3 : 2;
            case "monedas": return esquina ? (i % 3 == 0 ? 3 : 1) : (i % 4 == 0 ? 3 : 0);
            case "glitch": return i % 2 == 0 ? 2 : 0;
            case "ovni": return i % 3 == 0 ? 3 : 0;
            case "atardecer": return i % 2 == 0 ? 3 : 0;
            default: return i % 4 == 0 ? 3 : 0;
        }
        switch (skin) {
            case "bronce": return i % 6 == 0 ? 3 : 0;
            case "plata": return esquina ? (i % 2 == 0 ? 0 : 3) : (i % 4 == 0 ? 3 : 0);
            case "oro": return esquina ? (i % 3 == 0 ? 3 : 1) : (i % 4 == 0 ? 3 : 0);
            case "diamante": return esquina ? (i % 2 == 0 ? 2 : 3) : (i % 3 == 0 ? 3 : 2);
            case "neon": return 0;
            case "fuego": return i % 7 == 0 ? 3 : 0;
            case "arcoiris": return i % 2 == 0 ? 3 : 0;
            case "alien": return i % 3 == 0 ? 3 : 0;
            case "noescape": return i % 2 == 0 ? 2 : 0;
            default: return i % 2 == 0 ? 2 : 3;
        }
    }

    void agregarChispa(float x, float y, double ang, float vel, double nace, double vida, int tipo, float tam, int col) {
        if (chispas.size() >= MAX_CHISPAS) return;
        Chispa c = new Chispa();
        c.x = x; c.y = y; c.vx = (float) Math.cos(ang) * vel; c.vy = (float) Math.sin(ang) * vel;
        c.nace = nace; c.vida = vida; c.tipo = tipo; c.tam = tam; c.col = col;
        c.rot = rnd.nextFloat() * 360; c.vrot = (rnd.nextFloat() - 0.5f) * 900;
        chispas.add(c);
    }

    // la explosión del evento: Navidad estrellas · Halloween chispas · Año Nuevo confeti
    void explosionEvento(Logo L, Config cfg, int v, int h, double now, String ev) {
        int[] cs = coloresEvento(ev);
        float sc = escala(cfg), W = W(cfg), H = H(cfg);
        boolean izq = h == 1, arriba = v == 1;
        float x = izq ? L.x : L.x + W, y = arriba ? L.y : L.y + H;
        double centro = Math.atan2(arriba ? 1 : -1, izq ? 1 : -1);
        for (int i = 0; i < 30; i++) {
            int tipo = "navidad".equals(ev) ? 3 : "halloween".equals(ev) ? (i % 3 == 0 ? 3 : 0) : (i % 4 == 0 ? 3 : 2);
            float tam = (tipo == 3 ? 6 + rnd.nextFloat() * 6 : tipo == 2 ? 5 + rnd.nextFloat() * 4 : 2.6f + rnd.nextFloat() * 1.8f) * sc;
            agregarChispa(x, y, centro + (rnd.nextDouble() - 0.5) * 1.9, (220 + rnd.nextFloat() * 420) * sc,
                now + rnd.nextDouble() * 0.08, 0.7 + rnd.nextDouble() * 0.7, tipo, tam, cs[rnd.nextInt(cs.length)]);
        }
        agregarChispa(x, y, 0, 0, now, 0.7, 4, 170 * sc, cs[0]);
    }

    // el GORRITO del evento, arriba a la derecha del DVD (un poco ladeado); igual que en la PC.
    // Se dibuja UNA vez por tamaño en un Bitmap guardado (con sombras, pelusa y brillos) y luego solo se pega.
    final HashMap<String, Bitmap> gorros = new HashMap<>();
    final Paint gorroP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    void dibujarGorro(Canvas g, String ev, float lx, float ly, float w, float h, float op) {
        if (op <= 0.01f) return;
        float alto = h * 0.66f, ancho = alto * 0.86f;
        String clave = ev + (int) alto;
        Bitmap b = gorros.get(clave);
        if (b == null) {
            if (gorros.size() > 24) { for (Bitmap v : gorros.values()) v.recycle(); gorros.clear(); }
            b = Bitmap.createBitmap((int) Math.ceil(ancho * 2.1f), (int) Math.ceil(alto * 1.6f), Bitmap.Config.ARGB_8888);
            Canvas cb = new Canvas(b);
            cb.translate(ancho * 1.0f, alto * 1.3f);
            pintarGorro(cb, ev, ancho, alto);
            gorros.put(clave, b);
        }
        g.save();
        g.translate(lx + w * 0.80f, ly + h * 0.12f);
        g.rotate(20);
        gorroP.setAlpha((int) (255 * Math.min(1f, op)));
        g.drawBitmap(b, -ancho * 1.0f, -alto * 1.3f, gorroP);
        g.restore();
    }

    // pelusa blanca: bolitas encimadas con sombrita abajo (borde del gorro de Santa y pompones)
    static void pelusa(Canvas g, Paint p, float cx, float cy, float rx, float ry, int bolas, int semilla) {
        Random r = new Random(semilla);
        float[] x = new float[bolas], y = new float[bolas], rr = new float[bolas];
        for (int i = 0; i < bolas; i++) {
            double an = r.nextDouble() * Math.PI * 2; float d = (float) Math.sqrt(r.nextDouble());
            x[i] = cx + (float) Math.cos(an) * rx * 0.62f * d; y[i] = cy + (float) Math.sin(an) * ry * 0.55f * d;
            rr[i] = Math.min(rx, ry) * (0.42f + r.nextFloat() * 0.22f);
        }
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        p.setColor(Color.rgb(196, 204, 218));
        for (int i = 0; i < bolas; i++) g.drawCircle(x[i], y[i] + rr[i] * 0.22f, rr[i], p);
        p.setColor(Color.rgb(252, 252, 255));
        for (int i = 0; i < bolas; i++) g.drawCircle(x[i], y[i] - rr[i] * 0.06f, rr[i] * 0.92f, p);
        p.setColor(Color.argb(200, 255, 255, 255));
        for (int i = 0; i < bolas; i += 2) g.drawOval(new RectF(x[i] - rr[i] * 0.45f, y[i] - rr[i] * 0.6f, x[i] + rr[i] * 0.05f, y[i] - rr[i] * 0.2f), p);
    }

    static void estrellita(Canvas g, Paint p, float x, float y, float s, int col) {
        Path q = new Path();
        for (int j = 0; j < 8; j++) {
            double an = j * Math.PI / 4 - Math.PI / 2; float rr = j % 2 == 0 ? s : s * 0.3f;
            float px = x + (float) Math.cos(an) * rr, py = y + (float) Math.sin(an) * rr;
            if (j == 0) q.moveTo(px, py); else q.lineTo(px, py);
        }
        q.close();
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(col); g.drawPath(q, p);
    }

    static android.graphics.LinearGradient degradado(float x0, float y0, float x1, float y1, int c0, int c1) {
        return new android.graphics.LinearGradient(x0, y0, x1, y1, c0, c1, android.graphics.Shader.TileMode.CLAMP);
    }

    // el dibujo de cada gorro, con la base en (0,0) y la punta hacia arriba (y negativa); igual que PintarGorro de la PC
    static void pintarGorro(Canvas g, String ev, float ancho, float alto) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float lw = Math.max(1f, ancho * 0.035f);
        p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        if ("navidad".equals(ev)) {
            Path q = new Path();
            q.moveTo(-ancho * 0.5f, 0);
            q.cubicTo(-ancho * 0.45f, -alto * 0.55f, -ancho * 0.22f, -alto * 0.98f, ancho * 0.08f, -alto * 1.0f);
            q.cubicTo(ancho * 0.4f, -alto * 1.02f, ancho * 0.68f, -alto * 0.82f, ancho * 0.8f, -alto * 0.55f);
            q.cubicTo(ancho * 0.66f, -alto * 0.6f, ancho * 0.5f, -alto * 0.66f, ancho * 0.4f, -alto * 0.6f);
            q.cubicTo(ancho * 0.4f, -alto * 0.4f, ancho * 0.48f, -alto * 0.2f, ancho * 0.5f, 0);
            q.close();
            p.setStyle(Paint.Style.FILL);
            p.setShader(degradado(-ancho * 0.5f, -alto * 0.3f, ancho * 0.6f, -alto * 0.3f, Color.rgb(245, 60, 70), Color.rgb(160, 14, 30)));
            g.drawPath(q, p); p.setShader(null);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(lw); p.setColor(Color.rgb(110, 8, 20)); g.drawPath(q, p);
            Path pl = new Path(); pl.moveTo(ancho * 0.1f, -alto * 0.9f); pl.cubicTo(ancho * 0.28f, -alto * 0.84f, ancho * 0.38f, -alto * 0.74f, ancho * 0.42f, -alto * 0.62f);
            p.setStrokeWidth(lw * 1.4f); p.setColor(Color.argb(160, 110, 8, 20)); g.drawPath(pl, p);
            Path br = new Path(); br.moveTo(-ancho * 0.34f, -alto * 0.22f); br.cubicTo(-ancho * 0.32f, -alto * 0.52f, -ancho * 0.2f, -alto * 0.78f, -ancho * 0.02f, -alto * 0.9f);
            p.setStrokeWidth(lw * 1.8f); p.setColor(Color.argb(170, 255, 175, 180)); g.drawPath(br, p);
            p.setStyle(Paint.Style.FILL);
            RectF tira = new RectF(-ancho * 0.62f, -alto * 0.12f, ancho * 0.62f, alto * 0.14f);
            p.setColor(Color.rgb(196, 204, 218)); g.drawRoundRect(new RectF(tira.left, tira.top + alto * 0.03f, tira.right, tira.bottom + alto * 0.03f), alto * 0.13f, alto * 0.13f, p);
            p.setColor(Color.rgb(252, 252, 255)); g.drawRoundRect(tira, alto * 0.13f, alto * 0.13f, p);
            for (int i = 0; i < 9; i++) pelusa(g, p, -ancho * 0.56f + i * ancho * 0.14f, -alto * (i % 2 == 0 ? 0.03f : 0f), ancho * 0.12f, alto * 0.16f, 2, 11 + i);
            pelusa(g, p, ancho * 0.8f, -alto * 0.5f, ancho * 0.24f, ancho * 0.24f, 7, 5);
        } else if ("halloween".equals(ev)) {
            RectF ala = new RectF(-ancho * 0.95f, -alto * 0.13f, ancho * 0.95f, alto * 0.17f);
            p.setStyle(Paint.Style.FILL);
            p.setShader(degradado(0, ala.top, 0, ala.bottom, Color.rgb(95, 50, 140), Color.rgb(25, 10, 40))); g.drawOval(ala, p); p.setShader(null);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(lw); p.setColor(Color.rgb(15, 5, 25)); g.drawOval(ala, p);
            Path q = new Path();
            q.moveTo(-ancho * 0.46f, -alto * 0.02f); q.lineTo(-ancho * 0.2f, -alto * 0.55f);
            q.cubicTo(-ancho * 0.08f, -alto * 0.85f, ancho * 0.05f, -alto * 1.05f, ancho * 0.5f, -alto * 1.12f);
            q.cubicTo(ancho * 0.2f, -alto * 0.92f, ancho * 0.18f, -alto * 0.7f, ancho * 0.24f, -alto * 0.5f);
            q.lineTo(ancho * 0.46f, -alto * 0.02f); q.close();
            p.setStyle(Paint.Style.FILL);
            p.setShader(degradado(-ancho * 0.5f, 0, ancho * 0.5f, 0, Color.rgb(120, 60, 180), Color.rgb(35, 14, 58))); g.drawPath(q, p); p.setShader(null);
            p.setStyle(Paint.Style.STROKE); p.setColor(Color.rgb(15, 5, 25)); g.drawPath(q, p);
            p.setStrokeWidth(lw * 1.2f); p.setColor(Color.argb(140, 20, 8, 35));
            g.drawArc(new RectF(-ancho * 0.25f, -alto * 0.72f, ancho * 0.15f, -alto * 0.58f), 200, 120, false, p);
            g.drawArc(new RectF(-ancho * 0.3f, -alto * 0.5f, ancho * 0.2f, -alto * 0.36f), 20, 130, false, p);
            Path ci = new Path();
            ci.moveTo(-ancho * 0.44f, -alto * 0.05f); ci.lineTo(-ancho * 0.36f, -alto * 0.22f); ci.lineTo(ancho * 0.38f, -alto * 0.22f); ci.lineTo(ancho * 0.45f, -alto * 0.05f); ci.close();
            p.setStyle(Paint.Style.FILL);
            p.setShader(degradado(0, -alto * 0.22f, 0, -alto * 0.04f, Color.rgb(255, 160, 40), Color.rgb(210, 90, 10))); g.drawPath(ci, p); p.setShader(null);
            RectF heb = new RectF(-ancho * 0.1f, -alto * 0.235f, ancho * 0.12f, -alto * 0.035f);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.BUTT); p.setStrokeJoin(Paint.Join.MITER);
            p.setStrokeWidth(lw * 2.2f); p.setColor(Color.rgb(255, 225, 90)); g.drawRect(heb, p);
            p.setStrokeWidth(lw * 0.7f); p.setColor(Color.rgb(160, 110, 10)); g.drawRect(new RectF(heb.left - lw, heb.top - lw, heb.right + lw, heb.bottom + lw), p);
            estrellita(g, p, -ancho * 0.12f, -alto * 0.42f, ancho * 0.08f, Color.argb(230, 255, 225, 90));
            estrellita(g, p, ancho * 0.36f, -alto * 1.02f, ancho * 0.06f, Color.argb(230, 255, 225, 90));
        } else {
            Path cono = new Path();
            cono.moveTo(-ancho * 0.44f, 0); cono.lineTo(ancho * 0.02f, -alto * 1.02f); cono.lineTo(ancho * 0.44f, 0); cono.close();
            p.setStyle(Paint.Style.FILL);
            p.setShader(degradado(-ancho * 0.45f, 0, ancho * 0.45f, 0, Color.rgb(255, 230, 110), Color.rgb(225, 150, 20))); g.drawPath(cono, p); p.setShader(null);
            g.save(); g.clipPath(cono);
            int[] rayas = { Color.rgb(235, 60, 150), Color.rgb(60, 190, 255) };
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.BUTT); p.setStrokeWidth(ancho * 0.1f);
            for (int i = 0; i < 4; i++) { float t = (i + 0.6f) / 4.6f; p.setColor(rayas[i % 2]); g.drawLine(-ancho, -alto * t + alto * 0.14f, ancho, -alto * t - alto * 0.14f, p); }
            p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(230, 255, 255, 255));
            for (int i = 0; i < 6; i++) { float px = (i % 3 - 1) * ancho * 0.2f + (i / 3) * ancho * 0.08f, py = -alto * (0.25f + (i / 3) * 0.3f + (i % 3) * 0.05f); g.drawCircle(px, py, ancho * 0.035f, p); }
            Path sombra = new Path(); sombra.moveTo(ancho * 0.02f, -alto * 1.02f); sombra.lineTo(ancho * 0.44f, 0); sombra.lineTo(ancho * 0.2f, 0); sombra.close();
            p.setColor(Color.argb(70, 120, 60, 0)); g.drawPath(sombra, p);
            g.restore();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(lw); p.setStrokeJoin(Paint.Join.ROUND); p.setColor(Color.rgb(150, 95, 0)); g.drawPath(cono, p);
            int dientes = 9; Path fl = new Path();
            for (int i = 0; i <= dientes * 2; i++) { float fx = -ancho * 0.5f + i * ancho / (dientes * 2), fy = i % 2 == 0 ? -alto * 0.02f : alto * 0.1f; if (i == 0) fl.moveTo(fx, fy); else fl.lineTo(fx, fy); }
            fl.lineTo(ancho * 0.5f, -alto * 0.08f); fl.lineTo(-ancho * 0.5f, -alto * 0.08f); fl.close();
            p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(250, 250, 255)); g.drawPath(fl, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(lw * 0.8f); p.setColor(Color.rgb(190, 195, 210)); g.drawPath(fl, p);
            int[] pc = { Color.rgb(235, 60, 150), Color.rgb(60, 190, 255), Color.rgb(255, 230, 90), Color.rgb(120, 230, 120), Color.WHITE };
            p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(ancho * 0.06f);
            for (int i = 0; i < 14; i++) { double an = i * Math.PI * 2 / 14; float r = ancho * 0.2f; p.setColor(pc[i % pc.length]); g.drawLine(ancho * 0.02f, -alto * 1.04f, ancho * 0.02f + (float) Math.cos(an) * r, -alto * 1.04f + (float) Math.sin(an) * r, p); }
            estrellita(g, p, -ancho * 0.45f, -alto * 0.95f, ancho * 0.1f, Color.argb(240, 255, 240, 150));
            estrellita(g, p, ancho * 0.48f, -alto * 0.7f, ancho * 0.07f, Color.argb(240, 255, 255, 255));
        }
    }

    // mientras rebota, el evento suelta cositas: copos de nieve que caen (Navidad), brasas que suben (Halloween), destellos (Año Nuevo)
    double ultAmbiente;
    void emitirAmbiente(Config cfg, String ev, double now) {
        double dt = Math.max(0, Math.min(0.1, now - ultAmbiente)); ultAmbiente = now;
        int[] cs = coloresEvento(ev);
        float sc = escala(cfg), W = W(cfg), H = H(cfg);
        double rate = "navidad".equals(ev) ? 7 : "halloween".equals(ev) ? 6 : 5;
        for (int i = 0; i < logos.size() && i < 10; i++) {
            if (rnd.nextDouble() >= dt * rate) continue;
            Logo L = logos.get(i);
            float x = L.x + rnd.nextFloat() * W, y = L.y + H * (0.2f + rnd.nextFloat() * 0.6f);
            if ("navidad".equals(ev)) agregarChispa(x, y, Math.PI / 2, (35 + rnd.nextFloat() * 45) * sc, now, 2.2 + rnd.nextDouble(), 9, (3 + rnd.nextFloat() * 3.5f) * sc, Color.WHITE);
            else if ("halloween".equals(ev)) agregarChispa(x, y, -Math.PI / 2, (30 + rnd.nextFloat() * 40) * sc, now, 1.3 + rnd.nextDouble() * 0.8, 10, (1.6f + rnd.nextFloat() * 2.2f) * sc, cs[rnd.nextInt(3)]);
            else agregarChispa(x, y, rnd.nextDouble() * Math.PI * 2, (40 + rnd.nextFloat() * 60) * sc, now, 0.6 + rnd.nextDouble() * 0.5, 3, (3 + rnd.nextFloat() * 4) * sc, cs[rnd.nextInt(cs.length)]);
        }
    }
    // copo (9): cae despacio meciéndose · brasa (10): sube despacio, titila y se apaga
    final Paint pAmbiente = new Paint(Paint.ANTI_ALIAS_FLAG);
    void dibujarAmbiente(Canvas g, Chispa c, float t, float sc, float op) {
        float p = (float) (t / c.vida);
        float x = c.x + c.vx * t + (float) Math.sin(t * 2.2 + c.rot) * 10 * sc, y = c.y + c.vy * t;
        int a = (int) (255 * op * Math.min(1f, Math.min(p * 6, (1 - p) * 2.5f)));
        if (a <= 0) return;
        Paint q = pAmbiente;
        if (c.tipo == 9) {
            float r = c.tam;
            q.setStyle(Paint.Style.STROKE); q.setStrokeCap(Paint.Cap.ROUND); q.setStrokeWidth(Math.max(1f, r * 0.22f)); q.setColor(Color.argb(a, 255, 255, 255));
            for (int k = 0; k < 3; k++) {
                double an = (c.rot + t * 40) * Math.PI / 180 + k * Math.PI / 3;
                float dx = (float) Math.cos(an) * r, dy = (float) Math.sin(an) * r;
                g.drawLine(x - dx, y - dy, x + dx, y + dy, q);
            }
        } else {
            float tit = 0.6f + 0.4f * (float) Math.abs(Math.sin(t * 9 + c.rot));
            q.setStyle(Paint.Style.FILL);
            q.setColor(c.col); q.setAlpha((int) (a * 0.3f * tit)); g.drawCircle(x, y, c.tam * 2.2f, q);
            q.setColor(c.col); q.setAlpha((int) (a * tit)); g.drawCircle(x, y, c.tam, q);
        }
    }

    // rebote en una pared: chispitas que salen de donde pegó + un destello
    void chispasPared(Logo L, Config cfg, double now, boolean paredX, boolean izqOArriba) {
        String skin = skinEfectos();
        if (skin == null || "ninguno".equals(efectoCodigo(skin))) return;
        int[] cs = coloresChispa(skin);
        float sc = escala(cfg), W = W(cfg), H = H(cfg), x, y; double haciaDentro;
        if (paredX) { x = izqOArriba ? L.x : L.x + W; y = L.y + H / 2; haciaDentro = izqOArriba ? 0 : Math.PI; }
        else { x = L.x + W / 2; y = izqOArriba ? L.y : L.y + H; haciaDentro = izqOArriba ? Math.PI / 2 : -Math.PI / 2; }
        for (int i = 0; i < 14; i++) {
            int tipo = "bronce".equals(skin) ? 0 : tipoChispa(skin, i, false);
            float tam = (tipo == 2 ? 5 + rnd.nextFloat() * 3 : tipo == 3 ? 5 + rnd.nextFloat() * 4 : 2.2f + rnd.nextFloat() * 1.6f) * sc;
            agregarChispa(x, y, haciaDentro + (rnd.nextDouble() - 0.5) * 2.4, (170 + rnd.nextFloat() * 280) * sc,
                now, 0.35 + rnd.nextDouble() * 0.35, tipo, tam, cs[rnd.nextInt(cs.length)]);
        }
        agregarChispa(x, y, 0, 0, now, 0.28, 5, 34 * sc, cs[2]);
    }

    // esquina: explosión grande hacia adentro de la pantalla (v/h: 1 = Superior/izquierda)
    void explosionEsquina(Logo L, Config cfg, int v, int h, double now) {
        String evE = eventoAhora();
        if (evE != null && logos.size() <= LIMITE_MODO_LIGERO) explosionEvento(L, cfg, v, h, now, evE);
        String skin = skinEfectos();
        if (skin == null) return;
        int[] cs = coloresChispa(skin);
        float sc = escala(cfg), W = W(cfg), H = H(cfg);
        boolean izq = h == 1, arriba = v == 1;
        float x = izq ? L.x : L.x + W, y = arriba ? L.y : L.y + H;
        double centro = Math.atan2(arriba ? 1 : -1, izq ? 1 : -1);
        if ("alien".equals(skin)) agregarOvni(x, y, centro, now, sc);   // efecto ÚNICO de la skin Alien: el platillo volador
        if ("noescape".equals(skin)) agregarGlitch(x, y, centro, now, sc);   // efecto ÚNICO de la skin NO ESCAPE: la pantalla se rompe
        String ef = efectoCodigo(skin);   // skin de código: su efecto elegido en el panel
        if ("ninguno".equals(ef)) return;
        if ("ovni".equals(ef)) agregarOvni(x, y, centro, now, sc);
        if ("glitch".equals(ef)) agregarGlitch(x, y, centro, now, sc);
        if ("atardecer".equals(ef)) agregarAtardecer(x, y, centro, now, sc, cs[0]);   // efecto especial ATARDECER NEÓN
        agregarChispa(x, y, 0, 0, now, 0.75, 4, 150 * sc, cs[1]);
        if ("plata".equals(skin)) agregarChispa(x, y, 0, 0, now + 0.15, 0.75, 4, 210 * sc, cs[0]);
        if ("neon".equals(skin)) {   // neón: tres ondas de luz de colores
            agregarChispa(x, y, 0, 0, now + 0.1, 0.7, 4, 200 * sc, cs[1]);
            agregarChispa(x, y, 0, 0, now + 0.2, 0.7, 4, 250 * sc, cs[0]);
        }
        agregarChispa(x, y, 0, 0, now, 0.45, 5, 95 * sc, cs[2]);
        int n = "oro".equals(skin) ? 30 : "fuego".equals(skin) ? 50 : 40;
        for (int i = 0; i < n; i++) {
            int tipo = tipoChispa(skin, i, true);
            float tam = (tipo == 1 ? 7 + rnd.nextFloat() * 4 : tipo == 2 ? 6 + rnd.nextFloat() * 5 : tipo == 3 ? 5 + rnd.nextFloat() * 6 : 2 + rnd.nextFloat() * 2) * sc;
            agregarChispa(x, y, centro + (rnd.nextDouble() - 0.5) * 2.5, (260 + rnd.nextFloat() * 560) * sc,
                now + rnd.nextDouble() * 0.08, 0.9 + rnd.nextDouble() * 0.8, tipo, tam, cs[rnd.nextInt(cs.length)]);
        }
    }

    // ---- SKIN ALIEN: un PLATILLO VOLADOR llega a la esquina, la "abduce" con un rayo verde (con lucecitas que
    //      suben) y se va disparado (igual que en la PC). Chispa de tipo 6: x,y = la esquina, rot = hacia dentro.
    static final double VIDA_OVNI = 2.6;
    void agregarOvni(float x, float y, double haciaDentro, double now, float sc) {
        for (int i = chispas.size() - 1; i >= 0; i--) if (chispas.get(i).tipo == 6) chispas.remove(i);   // uno a la vez
        Chispa o = new Chispa();
        o.x = x; o.y = y; o.nace = now; o.vida = VIDA_OVNI; o.tipo = 6; o.tam = sc; o.rot = (float) haciaDentro; o.col = Color.rgb(120, 255, 90);
        chispas.add(o);
    }

    final Paint pOvni = new Paint(Paint.ANTI_ALIAS_FLAG);
    void dibujarOvni(Canvas g, float ex, float ey, float t, float esc, double haciaDentro, float op) {
        float dx = (float) Math.cos(haciaDentro), dy = (float) Math.sin(haciaDentro);
        float dist = 190 * esc;
        float hx = ex + dx * dist, hy = ey + dy * dist;
        float px, py, tam = 1f, alfa = 1f, rayo = 0f;
        if (t < 0.45f) {
            float k = 1 - (float) Math.pow(1 - t / 0.45f, 3);
            px = hx + dx * 260 * esc * (1 - k) - dy * 120 * esc * (1 - k); py = hy + dy * 260 * esc * (1 - k) + dx * 120 * esc * (1 - k);
            alfa = Math.min(1f, t / 0.2f); tam = 0.6f + 0.4f * k;
        } else if (t < 2.0f) {
            px = hx + (float) Math.sin(t * 2.3) * 6 * esc; py = hy + (float) Math.sin(t * 5) * 5 * esc;
            rayo = Math.min(1f, (t - 0.45f) / 0.15f) * Math.min(1f, (2.0f - t) / 0.15f);
        } else {
            float k = (t - 2.0f) / (float) (VIDA_OVNI - 2.0), e = k * k;
            px = hx + dx * 1100 * esc * e + dy * 300 * esc * e; py = hy + dy * 1100 * esc * e - dx * 300 * esc * e - 200 * esc * e;
            tam = 1 - 0.7f * k; alfa = 1 - k;
        }
        Paint p = pOvni;
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        if (rayo > 0) {
            float vx = ex - px, vy = ey - py, largo = (float) Math.sqrt(vx * vx + vy * vy);
            float ux = vx / largo, uy = vy / largo, nx = -uy, ny = ux;
            float a0 = 18 * esc, a1 = 70 * esc;
            float pul = 0.75f + 0.25f * (float) Math.sin(t * 22);
            Path cono = new Path();
            cono.moveTo(px + nx * a0, py + ny * a0); cono.lineTo(ex + nx * a1, ey + ny * a1); cono.lineTo(ex - nx * a1, ey - ny * a1); cono.lineTo(px - nx * a0, py - ny * a0); cono.close();
            p.setShader(new android.graphics.LinearGradient(px, py, ex, ey, Color.argb((int) (150 * rayo * pul * op), 120, 255, 90), Color.argb((int) (40 * rayo * op), 120, 255, 90), android.graphics.Shader.TileMode.CLAMP));
            g.drawPath(cono, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f * esc); p.setColor(Color.argb((int) (120 * rayo * op), 200, 255, 180));
            g.drawLine(px + nx * a0, py + ny * a0, ex + nx * a1, ey + ny * a1, p);
            g.drawLine(px - nx * a0, py - ny * a0, ex - nx * a1, ey - ny * a1, p);
            p.setStrokeWidth(2f * esc);
            for (int k = 0; k < 3; k++) {   // anillos que bajan por el rayo
                float f = (float) (((t * 1.6) + k / 3.0) % 1.0);
                float cx = px + vx * f, cy = py + vy * f, r = a0 + (a1 - a0) * f;
                p.setColor(Color.argb((int) (140 * rayo * (1 - f * 0.6f) * op), 210, 255, 190));
                g.save(); g.translate(cx, cy); g.rotate((float) Math.toDegrees(Math.atan2(ny, nx)));
                g.drawOval(new RectF(-r, -r * 0.28f, r, r * 0.28f), p);
                g.restore();
            }
            p.setStyle(Paint.Style.FILL);
            for (int k = 0; k < 8; k++) {   // lucecitas "abducidas" que suben
                float f = (float) (((t * 0.9) + k / 8.0) % 1.0);
                float lado = (float) Math.sin(k * 2.7 + t * 3) * (a1 - (a1 - a0) * (1 - f)) * 0.55f;
                float cx = ex - vx * f + nx * lado, cy = ey - vy * f + ny * lado, r = (2.5f + 1.5f * (float) Math.sin(t * 9 + k)) * esc;
                p.setColor(k % 3 == 0 ? Color.WHITE : Color.rgb(190, 255, 160)); p.setAlpha((int) (230 * rayo * op));
                g.drawCircle(cx, cy, r, p);
            }
        }
        int A = (int) (255 * alfa * op);
        if (A <= 0) return;
        float W = 86 * esc * tam, H = 26 * esc * tam;
        g.save();
        g.translate(px, py); g.rotate((float) Math.sin(t * 3) * 6);
        p.setShader(new android.graphics.RadialGradient(0, H * 0.45f, W * 0.6f, Color.argb(A * 120 / 255, 120, 255, 90), Color.argb(0, 120, 255, 90), android.graphics.Shader.TileMode.CLAMP));
        g.drawOval(new RectF(-W * 0.55f, -H * 0.2f, W * 0.55f, H * 1.1f), p);
        RectF cupula = new RectF(-W * 0.24f, -H * 1.05f, W * 0.24f, H * 0.2f);
        p.setShader(new android.graphics.LinearGradient(0, cupula.top, 0, cupula.bottom, Color.argb(A * 200 / 255, 200, 255, 200), Color.argb(A * 160 / 255, 60, 170, 70), android.graphics.Shader.TileMode.CLAMP));
        g.drawOval(cupula, p);
        p.setShader(null);
        float ca = W * 0.11f;   // el alien adentro
        p.setColor(Color.rgb(110, 220, 90)); p.setAlpha(A);
        g.drawOval(new RectF(-ca, -H * 0.82f, ca, -H * 0.82f + ca * 2.2f), p);
        p.setColor(Color.rgb(10, 10, 14)); p.setAlpha(A);
        g.drawOval(new RectF(-ca * 0.75f, -H * 0.82f + ca * 0.8f, -ca * 0.1f, -H * 0.82f + ca * 1.3f), p);
        g.drawOval(new RectF(ca * 0.1f, -H * 0.82f + ca * 0.8f, ca * 0.75f, -H * 0.82f + ca * 1.3f), p);
        RectF cuerpo = new RectF(-W / 2, -H * 0.35f, W / 2, H * 0.45f);
        p.setShader(new android.graphics.LinearGradient(0, cuerpo.top, 0, cuerpo.bottom, Color.argb(A, 235, 238, 245), Color.argb(A, 90, 95, 110), android.graphics.Shader.TileMode.CLAMP));
        g.drawOval(cuerpo, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.2f * esc); p.setColor(Color.rgb(60, 64, 76)); p.setAlpha(A);
        g.drawOval(cuerpo, p);
        p.setStyle(Paint.Style.FILL);
        int[] luces = { Color.rgb(255, 80, 80), Color.rgb(255, 230, 80), Color.rgb(120, 255, 90), Color.rgb(90, 200, 255), Color.rgb(220, 120, 255) };
        for (int k = 0; k < 7; k++) {
            float lx = -W * 0.38f + k * W * 0.76f / 6, ly = H * 0.1f + H * 0.05f * (float) (1 - Math.abs(k - 3) / 3.0);
            boolean on = ((int) (t * 12) + k) % 3 == 0;
            p.setColor(luces[k % luces.length]); p.setAlpha(on ? A : A / 3);
            g.drawCircle(lx, ly, (on ? 3.2f : 2.2f) * esc * tam, p);
        }
        g.restore();
    }

    // ---- SKIN NO ESCAPE: la pantalla "se rompe" en la esquina (igual que en la PC). Chispa de tipo 7 (vrot = semilla).
    static final double VIDA_GLITCH = 2.0;
    void agregarGlitch(float x, float y, double haciaDentro, double now, float sc) {
        for (int i = chispas.size() - 1; i >= 0; i--) if (chispas.get(i).tipo == 7) chispas.remove(i);
        Chispa o = new Chispa();
        o.x = x; o.y = y; o.nace = now; o.vida = VIDA_GLITCH; o.tipo = 7; o.tam = sc; o.rot = (float) haciaDentro; o.vrot = rnd.nextInt(100000); o.col = Color.rgb(255, 40, 40);
        chispas.add(o);
    }

    final Paint pGlitch = new Paint(Paint.ANTI_ALIAS_FLAG);
    void dibujarGlitch(Canvas g, float ex, float ey, float t, float esc, double haciaDentro, int semilla, float op) {
        float vida = (float) VIDA_GLITCH, k = 1 - t / vida;
        float alfa = Math.min(1f, k * 2.2f) * op;
        if (alfa <= 0) return;
        Paint p = pGlitch;
        p.setShader(null);
        java.util.Random r = new java.util.Random(semilla);
        float dx = (float) Math.cos(haciaDentro), dy = (float) Math.sin(haciaDentro);
        float cx = ex + dx * 190 * esc, cy = ey + dy * 190 * esc;
        java.util.Random rb = new java.util.Random(semilla + (int) (t / 0.06f) * 31);

        // 1) FLASH al pegar (igual que en la PC)
        if (t < 0.22f) {
            float f = t / 0.22f, rad = (40 + 260 * f) * esc;
            int centro = f < 0.35f ? Color.argb((int) (220 * (1 - f) * op), 255, 255, 255) : Color.argb((int) (200 * (1 - f) * op), 255, 30, 30);
            p.setStyle(Paint.Style.FILL);
            p.setShader(new android.graphics.RadialGradient(ex, ey, rad, centro, Color.argb(0, 255, 30, 30), android.graphics.Shader.TileMode.CLAMP));
            g.drawCircle(ex, ey, rad, p);
            p.setShader(null);
        }

        // 2) GRIETAS EN TELARAÑA
        float crece = Math.min(1f, t / 0.16f);
        final int nRayas = 9;
        float[][] rx = new float[nRayas][7], ry = new float[nRayas][7];
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        for (int i = 0; i < nRayas; i++) {
            double ang = haciaDentro - 0.85 + 1.7 * i / (nRayas - 1) + (r.nextDouble() - 0.5) * 0.18;
            float largo = (190 + r.nextFloat() * 190) * esc * crece;
            Path pa = new Path(), sombra = new Path();
            float px = ex, py = ey;
            for (int j = 0; j < 7; j++) {
                rx[i][j] = px; ry[i][j] = py;
                if (j == 0) { pa.moveTo(px, py); sombra.moveTo(px - 1.5f * esc, py + esc); } else { pa.lineTo(px, py); sombra.lineTo(px - 1.5f * esc, py + esc); }
                double a2 = ang + (r.nextDouble() - 0.5) * 0.5;
                px += (float) Math.cos(a2) * largo / 7; py += (float) Math.sin(a2) * largo / 7;
            }
            p.setStrokeWidth(3f * esc); p.setColor(Color.argb((int) (140 * alfa), 0, 229, 255)); g.drawPath(sombra, p);
            p.setStrokeWidth(1.7f * esc); p.setColor(Color.argb((int) (240 * alfa), 255, 255, 255)); g.drawPath(pa, p);
        }
        if (crece >= 1) {
            p.setStrokeWidth(1.1f * esc); p.setColor(Color.argb((int) (170 * alfa), 255, 255, 255));
            for (int anillo = 2; anillo <= 4; anillo += 2)
                for (int i = 0; i < nRayas - 1; i++) {
                    float mx = (rx[i][anillo] + rx[i + 1][anillo]) / 2 + (r.nextFloat() - 0.5f) * 10 * esc;
                    float my = (ry[i][anillo] + ry[i + 1][anillo]) / 2 + (r.nextFloat() - 0.5f) * 10 * esc;
                    g.drawLine(rx[i][anillo], ry[i][anillo], mx, my, p);
                    g.drawLine(mx, my, rx[i + 1][anillo], ry[i + 1][anillo], p);
                }
        }
        p.setStyle(Paint.Style.FILL);

        // 3) ESTÁTICA DE TELE
        if (t < 1.3f && rb.nextDouble() < 0.8) {
            float sw = 300 * esc, sh = 120 * esc, sx = cx - sw / 2 + (rb.nextFloat() - 0.5f) * 40 * esc, sy = cy - sh / 2 - 70 * esc;
            float paso = 5 * esc;
            int nivel = (int) (105 * alfa * (t < 0.6f ? 1 : 0.6f));
            for (float yy = sy; yy < sy + sh; yy += paso)
                for (float xx = sx; xx < sx + sw; xx += paso) {
                    if (rb.nextDouble() < 0.45) continue;
                    int v = 60 + rb.nextInt(195);
                    p.setColor(Color.argb(nivel, v, v, v));
                    g.drawRect(xx, yy, xx + paso, yy + paso, p);
                }
        }

        // 4) BARRAS DE GLITCH
        int[] cols = { Color.rgb(255, 30, 30), Color.rgb(0, 229, 255), Color.WHITE };
        int barras = t < 0.9f ? 9 : 4;
        for (int i = 0; i < barras; i++) {
            float bw = (60 + rb.nextFloat() * 300) * esc, bh = (2 + rb.nextFloat() * 9) * esc;
            float bx = cx + (rb.nextFloat() - 0.5f) * 360 * esc - bw / 2, by = cy + (rb.nextFloat() - 0.5f) * 260 * esc;
            p.setColor(cols[rb.nextInt(cols.length)]); p.setAlpha((int) ((90 + rb.nextInt(110)) * alfa));
            g.drawRect(bx, by, bx + bw, by + bh, p);
        }

        // 5) "NO ESCAPE" cortado en tiras que se corren + "ERROR 404"
        if (((int) (t / 0.07f) % 7) != 5) {
            p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD)); p.setTextSize(52 * esc); p.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm = p.getFontMetrics();
            float alto = fm.descent - fm.ascent, base = cy - 70 * esc + alto / 2 - fm.descent, top = base + fm.ascent;
            float ancho = p.measureText("NO ESCAPE");
            int tiras = 6;
            for (int i = 0; i < tiras; i++) {
                float y0 = top + alto * i / tiras;
                float corre = rb.nextDouble() < 0.4 ? (rb.nextFloat() - 0.5f) * 40 * esc : 0;
                g.save();
                g.clipRect(cx - ancho / 2 - 60 * esc, y0, cx + ancho / 2 + 60 * esc, y0 + alto / tiras + 1);
                p.setColor(Color.rgb(0, 229, 255)); p.setAlpha((int) (200 * alfa)); g.drawText("NO ESCAPE", cx + corre + 4 * esc, base - esc, p);
                p.setColor(Color.rgb(255, 26, 26)); p.setAlpha((int) (230 * alfa)); g.drawText("NO ESCAPE", cx + corre - 4 * esc, base + esc, p);
                p.setColor(Color.WHITE); p.setAlpha((int) (255 * alfa)); g.drawText("NO ESCAPE", cx + corre, base, p);
                g.restore();
            }
            p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)); p.setTextSize(20 * esc);
            float x2 = cx + (rb.nextFloat() - 0.5f) * 6 * esc, y2 = base + fm.descent + 22 * esc;
            float w2 = p.measureText("ERROR 404");
            p.setColor(Color.BLACK); p.setAlpha((int) (170 * alfa)); g.drawRect(x2 - w2 / 2 - 6 * esc, y2 - 19 * esc, x2 + w2 / 2 + 6 * esc, y2 + 6 * esc, p);
            p.setColor(Color.rgb(255, 26, 26)); p.setAlpha((int) (230 * alfa)); g.drawText("ERROR 404", x2, y2, p);
        }
    }

    // ---- EFECTO ESPECIAL "ATARDECER NEÓN" (skins de código; igual que la PC): sol retro con franjas que sube sobre
    //      el horizonte, palmeras a los lados y piso de cuadrícula neón que corre hacia ti. Chispa de tipo 8.
    static final double VIDA_ATARDECER = 2.6;
    void agregarAtardecer(float x, float y, double haciaDentro, double now, float sc, int col) {
        for (int i = chispas.size() - 1; i >= 0; i--) if (chispas.get(i).tipo == 8) chispas.remove(i);
        Chispa o = new Chispa();
        o.x = x; o.y = y; o.nace = now; o.vida = VIDA_ATARDECER; o.tipo = 8; o.tam = sc; o.rot = (float) haciaDentro; o.col = col;
        chispas.add(o);
    }

    final Paint pAtardecer = new Paint(Paint.ANTI_ALIAS_FLAG);
    static void palmeraNeon(Canvas g, float x, float y, float alto, float inclina, Paint p) {
        float tx = x + inclina * alto, ty = y - alto;
        Path t = new Path();
        t.moveTo(x - alto * 0.04f, y);
        t.quadTo(x + inclina * alto * 0.25f - alto * 0.03f, y - alto * 0.5f, tx - alto * 0.015f, ty);
        t.lineTo(tx + alto * 0.015f, ty);
        t.quadTo(x + inclina * alto * 0.25f + alto * 0.03f, y - alto * 0.5f, x + alto * 0.04f, y);
        t.close(); g.drawPath(t, p);
        for (int i = 0; i < 7; i++) {
            double ang = Math.PI * (1.08 + i * 0.14);
            float largo = alto * (0.5f + 0.1f * (i % 2));
            float fx = tx + (float) (Math.cos(ang) * largo), fy = ty + (float) (Math.sin(ang) * largo * 0.5) + largo * 0.45f;
            float mx = tx + (float) (Math.cos(ang) * largo * 0.55), my = ty + (float) (Math.sin(ang) * largo * 0.7);
            float an = alto * 0.07f;
            Path h = new Path();
            h.moveTo(tx, ty);
            h.cubicTo(mx, my - an, mx, my + an * 0.2f, fx, fy);
            h.cubicTo(mx, my + an, mx, my + an * 0.6f, tx, ty);
            h.close(); g.drawPath(h, p);
        }
    }

    void dibujarAtardecer(Canvas g, float ex, float ey, float t, float esc, double haciaDentro, int col, float op) {
        float vida = (float) VIDA_ATARDECER;
        float alfa = (t < 0.25f ? t / 0.25f : t > vida - 0.6f ? (vida - t) / 0.6f : 1f) * op;
        if (alfa <= 0) return;
        Paint p = pAtardecer;
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        float dx = (float) Math.cos(haciaDentro), dy = (float) Math.sin(haciaDentro);
        float cx = ex + dx * 210 * esc, cy = ey + dy * 170 * esc;
        float R = 82 * esc, horizonte = cy + 30 * esc, ancho = 260 * esc;
        float sube = 1 - (float) Math.pow(1 - Math.min(1, t / 0.7f), 3);
        float sy = horizonte + R * 0.9f - (R * 0.9f + R * 0.15f) * sube;
        int A = (int) (255 * alfa);
        // brillo detrás
        p.setShader(new android.graphics.RadialGradient(cx, sy, R * 2.2f, Color.argb((int) (110 * alfa), 255, 90, 170), Color.argb(0, 255, 90, 170), android.graphics.Shader.TileMode.CLAMP));
        g.drawCircle(cx, sy, R * 2.2f, p);
        // SOL con franjas (solo arriba del horizonte)
        Path sol = new Path(); sol.addCircle(cx, sy, R, Path.Direction.CW);
        Path arriba = new Path(); arriba.addRect(cx - R - 2, sy - R - 2, cx + R + 2, horizonte, Path.Direction.CW);
        sol.op(arriba, Path.Op.INTERSECT);
        float corre = (t * 18 * esc) % (R * 0.17f);
        for (int k = -2; k < 7; k++) {
            float yk = sy - R * 0.3f + k * R * 0.17f + corre, hk = R * (0.025f + Math.max(0, k + 2) * 0.016f);
            Path franja = new Path(); franja.addRect(cx - R - 2, yk, cx + R + 2, yk + hk, Path.Direction.CW);
            sol.op(franja, Path.Op.DIFFERENCE);
        }
        p.setShader(new android.graphics.LinearGradient(0, sy - R, 0, sy + R, Color.argb(A, 255, 230, 90), Color.argb(A, 255, 40, 150), android.graphics.Shader.TileMode.CLAMP));
        g.drawPath(sol, p);
        p.setShader(null);
        // PISO DE CUADRÍCULA NEÓN
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(col); p.setAlpha((int) (90 * alfa)); p.setStrokeWidth(6 * esc);
        g.drawLine(cx - ancho, horizonte, cx + ancho, horizonte, p);
        p.setAlpha((int) (230 * alfa)); p.setStrokeWidth(2 * esc);
        g.drawLine(cx - ancho, horizonte, cx + ancho, horizonte, p);
        float hondo = 120 * esc;
        for (int k = 0; k < 6; k++) {
            float f = (float) (((t * 0.8) + k / 6.0) % 1.0), yy = horizonte + f * f * hondo, media = ancho * (0.55f + 0.45f * f);
            p.setAlpha((int) (220 * alfa * (0.35f + 0.65f * f))); p.setStrokeWidth((1 + 1.5f * f) * esc);
            g.drawLine(cx - media, yy, cx + media, yy, p);
        }
        p.setAlpha((int) (150 * alfa)); p.setStrokeWidth(1.5f * esc);
        for (int k = -5; k <= 5; k++) g.drawLine(cx + k * ancho * 0.1f, horizonte, cx + k * ancho * 0.22f, horizonte + hondo, p);
        // PALMERAS
        p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(80, 18, 96)); p.setAlpha((int) (235 * alfa));
        palmeraNeon(g, cx - R * 1.45f, horizonte + 2 * esc, R * 1.5f, 0.12f, p);
        palmeraNeon(g, cx + R * 1.5f, horizonte + 2 * esc, R * 1.2f, -0.15f, p);
    }

    void dibujarChispas(Canvas canvas, Config cfg, double now) {
        if (chispas.isEmpty()) return;
        for (int i = chispas.size() - 1; i >= 0; i--) { Chispa c = chispas.get(i); if (now - c.nace > c.vida || now < c.nace - 1) chispas.remove(i); }
        float sc = escala(cfg), grav = 900f * sc, op = Cheats.fantasma ? 0.35f : 1f;
        for (int i = 0, n = chispas.size(); i < n; i++) {
            Chispa c = chispas.get(i);
            float t = (float) (now - c.nace);
            if (t < 0) continue;
            if (c.tipo == 6) { dibujarOvni(canvas, c.x, c.y, t, c.tam, c.rot, op); continue; }   // el platillo de la skin Alien
            if (c.tipo == 8) { dibujarAtardecer(canvas, c.x, c.y, t, c.tam, c.rot, c.col, op); continue; }   // el atardecer neón
            if (c.tipo == 9 || c.tipo == 10) { dibujarAmbiente(canvas, c, t, sc, op); continue; }   // copos y brasas del evento
            if (c.tipo == 7) { dibujarGlitch(canvas, c.x, c.y, t, c.tam, c.rot, (int) c.vrot, op); continue; }   // la pantalla rota de NO ESCAPE
            float p = (float) (t / c.vida), k = 1f - p;
            float freno = (float) ((1 - Math.exp(-2.2 * t)) / 2.2), lento = (float) Math.exp(-2.2 * t);
            float gr = c.tipo <= 2 ? grav : c.tipo == 3 ? grav * 0.2f : 0f;
            float x = c.x + c.vx * freno, y = c.y + c.vy * freno + 0.5f * gr * t * t;
            int a = (int) (255 * Math.min(1f, k * 1.4f) * op);
            if (a <= 0) continue;
            float rot = c.rot + c.vrot * t;
            pChispa.setShader(null);
            pChispa.setColor(c.col); pChispa.setAlpha(a);
            switch (c.tipo) {
                case 0: {   // chispa: una rayita en la dirección en que va
                    float vx = c.vx * lento, vy = c.vy * lento + gr * t;
                    pChispa.setStyle(Paint.Style.STROKE); pChispa.setStrokeWidth(c.tam); pChispa.setStrokeCap(Paint.Cap.ROUND);
                    canvas.drawLine(x, y, x - vx * 0.03f, y - vy * 0.03f, pChispa);
                    break;
                }
                case 1: {   // moneda que gira
                    float ancho = Math.max(1.5f, c.tam * Math.abs((float) Math.cos(Math.toRadians(rot))));
                    pChispa.setStyle(Paint.Style.FILL);
                    canvas.drawOval(x - ancho / 2, y - c.tam / 2, x + ancho / 2, y + c.tam / 2, pChispa);
                    pChispa.setStyle(Paint.Style.STROKE); pChispa.setStrokeWidth(Math.max(1f, c.tam * 0.14f));
                    pChispa.setColor(Color.rgb(150, 95, 0)); pChispa.setAlpha(a);
                    canvas.drawOval(x - ancho / 2, y - c.tam / 2, x + ancho / 2, y + c.tam / 2, pChispa);
                    break;
                }
                case 2: {   // astilla de cristal: rombo que gira
                    double r = Math.toRadians(rot), co = Math.cos(r), si = Math.sin(r);
                    float[][] f = { { 0, -1 }, { 0.45f, 0 }, { 0, 1 }, { -0.45f, 0 } };
                    pathChispa.reset();
                    for (int j = 0; j < 4; j++) {
                        float px = f[j][0] * c.tam, py = f[j][1] * c.tam;
                        float xx = x + (float) (px * co - py * si), yy = y + (float) (px * si + py * co);
                        if (j == 0) pathChispa.moveTo(xx, yy); else pathChispa.lineTo(xx, yy);
                    }
                    pathChispa.close();
                    pChispa.setStyle(Paint.Style.FILL); pChispa.setAlpha((int) (a * 0.75f));
                    canvas.drawPath(pathChispa, pChispa);
                    pChispa.setStyle(Paint.Style.STROKE); pChispa.setStrokeWidth(Math.max(1f, sc)); pChispa.setColor(Color.WHITE); pChispa.setAlpha(a);
                    canvas.drawPath(pathChispa, pChispa);
                    break;
                }
                case 3: {   // estrella de 4 puntas que titila
                    float s = c.tam * (0.55f + 0.45f * (float) Math.abs(Math.sin(t * 14 + c.rot)));
                    pathChispa.reset();
                    for (int j = 0; j < 8; j++) {
                        double an = j * Math.PI / 4; float rr = j % 2 == 0 ? s : s * 0.22f;
                        float xx = x + (float) (Math.cos(an) * rr), yy = y + (float) (Math.sin(an) * rr);
                        if (j == 0) pathChispa.moveTo(xx, yy); else pathChispa.lineTo(xx, yy);
                    }
                    pathChispa.close();
                    pChispa.setStyle(Paint.Style.FILL);
                    canvas.drawPath(pathChispa, pChispa);
                    break;
                }
                case 4: {   // onda de choque: un aro que se abre rápido
                    float r = c.tam * (1 - (1 - p) * (1 - p) * (1 - p));
                    pChispa.setStyle(Paint.Style.STROKE); pChispa.setStrokeWidth(Math.max(1f, 5 * sc * k)); pChispa.setAlpha((int) (a * 0.8f));
                    canvas.drawCircle(x, y, r, pChispa);
                    break;
                }
                default: {  // destello: un círculo de luz que crece y se apaga
                    float r = Math.max(1f, c.tam * (0.35f + 0.65f * p));
                    int centro = Color.argb((int) (a * 0.85f), Color.red(c.col), Color.green(c.col), Color.blue(c.col));
                    pChispa.setStyle(Paint.Style.FILL);
                    pChispa.setShader(new android.graphics.RadialGradient(x, y, r, centro, Color.argb(0, Color.red(c.col), Color.green(c.col), Color.blue(c.col)), android.graphics.Shader.TileMode.CLAMP));
                    canvas.drawCircle(x, y, r, pChispa);
                    pChispa.setShader(null);
                    break;
                }
            }
        }
    }

    // ---- SKIN de la tienda: se revisa cada 2 s (si cambia, se vuelven a preparar los dibujos) ----
    String skinCache; long skinRevisado; boolean skinLeida;
    String skinActiva() {
        long ahora = System.currentTimeMillis();
        if (!skinLeida || ahora - skinRevisado > 2000) {
            skinRevisado = ahora;
            String s = null;
            try { s = Estadisticas.skinActiva(getContext()); } catch (Exception e) { }
            if (skinLeida && !java.util.Objects.equals(s, skinCache)) { sprites.clear(); halos.clear(); }
            skinCache = s; skinLeida = true;
            if (Estadisticas.esCodigo(s)) Estadisticas.infoCodigo(getContext(), Estadisticas.codigoDe(s));   // efecto, rebote y color del código
        }
        return usaImagen() ? null : skinCache;
    }

    Bitmap getSprite(int color, Config cfg) {
        String skin = skinActiva();   // con skin el logo es de metal (no cambia de color)
        if (skin != null) color = Color.WHITE;
        int clave = usaImagen() ? 0 : skin != null ? 1 : color;   // la imagen no cambia de color
        Bitmap b = sprites.get(clave);
        if (b != null) return b;
        if (usaMascara(cfg)) {
            prepararMascara(cfg);
            b = tenir(preSprite, color);
            if (skin != null) Estadisticas.metalizar(b, skin);
            sprites.put(clave, b);
            return b;
        }
        float sc = escala(cfg);
        b = Bitmap.createBitmap(Math.max(1, (int) Math.ceil(W(cfg)) + 1), Math.max(1, (int) Math.ceil(H(cfg)) + 1), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(sc, sc);
        if (usaImagen()) c.drawBitmap(imagenLogo, null, rectImagen(cfg), new Paint(Paint.FILTER_BITMAP_FLAG));
        else if (disco(cfg)) drawDisc(c, color);
        else if (reloj(cfg)) { Paint pr = new Paint(Paint.ANTI_ALIAS_FLAG); pr.setColor(color); c.drawPath(relojForma(), pr); }
        else drawDvdLogo(c, color);
        if (skin != null) Estadisticas.metalizar(b, skin);
        sprites.put(clave, b);
        return b;
    }

    // Brillo igual que en Windows: contornos anchos del logo (color por fuera, blanco por dentro)
    Bitmap getHalo(int color, Config cfg) {
        Bitmap b = halos.get(color);
        if (b != null) return b;
        if (usaMascara(cfg)) {
            // brillo con la forma del logo: la parte de afuera teñida del color + la parte blanca de adentro
            prepararMascara(cfg);
            b = tenir(preHaloColor, color);
            new Canvas(b).drawBitmap(preHaloBlanco, 0, 0, null);
            halos.put(color, b);
            return b;
        }
        float sc = escala(cfg);
        b = Bitmap.createBitmap((int) Math.ceil((baseW(cfg) + PAD * 2) * sc), (int) Math.ceil((baseH(cfg) + PAD * 2) * sc), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(sc, sc);
        c.translate(PAD, PAD);
        Bitmap m = (!usaImagen() && !disco(cfg) && "DVD".equals(textoLogo(cfg))) ? mascaraLogo() : null;
        if (m != null) {
            // brillo con la forma del logo de la imagen: copias del logo corridas en círculos,
            // de color por fuera y blancas por dentro, muy transparentes
            RectF r = rectMascara(m);
            Paint pm = new Paint(Paint.FILTER_BITMAP_FLAG);
            for (int anillo = 6; anillo >= 1; anillo--) {
                float radio = anillo * 7f;
                pm.setColorFilter(new android.graphics.PorterDuffColorFilter(anillo > 3 ? color : Color.WHITE, PorterDuff.Mode.SRC_IN));
                pm.setAlpha(18);
                for (int k = 0; k < 16; k++) {
                    double a = k * Math.PI / 8;
                    RectF rr = new RectF(r); rr.offset((float) (Math.cos(a) * radio), (float) (Math.sin(a) * radio));
                    c.drawBitmap(m, null, rr, pm);
                }
            }
            pm.setColorFilter(new android.graphics.PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            pm.setAlpha(150);
            c.drawBitmap(m, null, r, pm);
            halos.put(color, b);
            return b;
        }
        Path shape = shapePath(cfg);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        for (int i = 9; i >= 1; i--) {
            p.setColor(i > 5 ? color : Color.WHITE);
            p.setAlpha(55);
            p.setStrokeWidth(i * 4.5f);
            c.drawPath(shape, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.WHITE); p.setAlpha(150);
        c.drawPath(shape, p);
        halos.put(color, b);
        return b;
    }

    Path shapePath(Config cfg) {
        Path p = new Path();
        if (usaImagen()) { p.addRect(rectImagen(cfg), Path.Direction.CW); return p; }
        if (disco(cfg)) { p.addOval(new RectF(0, 0, 150, 150), Path.Direction.CW); return p; }
        if (reloj(cfg)) return relojForma();   // el brillo con la forma de la hora
        p.addPath(lettersPath());
        discoConPuntas(p, discRect());
        // ™ chiquita y escondida arriba a la derecha (como en el logo clásico)
        Paint tm = new Paint(Paint.ANTI_ALIAS_FLAG);
        tm.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tm.setTextSize(8);
        Path tmPath = new Path();
        tm.getTextPath("TM", 0, 2, 220 - 15, 8, tmPath);
        p.addPath(tmPath);
        return p;
    }

    // Disco visto de lado: delgado y más ancho que las letras
    static RectF discRect() { return new RectF(2, 80, 220 - 2, 104); }

    // Letras anchas, planas e inclinadas (misma transformación que en Windows). Usa el texto del logo.
    Path lettersPath() {
        String texto = textoLogo(Config.actual);
        boolean clasico = "DVD".equals(texto);
        Path letters = new Path();
        if (clasico) letrasDvdDibujadas(letters);   // las del logo clásico, dibujadas a mano
        else {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTypeface(black);
            p.setTextSize(100);
            p.getTextPath(texto, 0, texto.length(), 0, 0, letters);
        }
        RectF lb = new RectF();
        letters.computeBounds(lb, true);
        if (lb.width() < 1 || lb.height() < 1) return letters;
        float ancho = 220 - 12, alto = 74;
        float sx = ancho * 0.88f / lb.width();
        float sy = Math.min(alto / lb.height(), sx * 1.6f);   // textos largos: no se aplastan demasiado
        if (clasico) { sx = (220 - 22) / lb.width(); sy = 60f / lb.height(); }   // las del logo clásico son muy anchas y bajitas
        float h = lb.height() * sy, w = lb.width() * sx;
        float x0 = 6 + (ancho * 0.88f - w) / 2, y0 = (clasico ? 77 : alto) - h;
        Matrix m = new Matrix();
        m.setTranslate(x0, y0);
        m.preSkew(-0.18f, 0);                       // inclinación hacia la derecha
        m.preTranslate(h * 0.18f, 0);
        m.preScale(sx, sy);
        m.preTranslate(-lb.left, -lb.top);
        letters.transform(m);
        return letters;
    }

    // "DVD" como en el logo clásico (igual que en Windows): cada D es un palito delgado con una panza
    // redonda grande con hueco, y la V es una cuña delgada entre las dos D. Alto 100.
    static void letrasDvdDibujadas(Path p) {
        letraD(p, 0, 150);
        // V: brazo izquierdo grueso, brazo derecho delgado, punta abajo bien afilada
        p.moveTo(140, 0); p.lineTo(178, 0); p.lineTo(205, 70); p.lineTo(240, 0);
        p.lineTo(258, 0); p.lineTo(212, 100); p.lineTo(196, 100); p.close();
        letraD(p, 225, 150);
    }

    // D del logo clásico: lado izquierdo muy inclinado, panza redonda y ranura larga acostada
    static void letraD(Path p, float x0, float w) {
        final float inclina = 0.30f, grueso = 22, panza = 24;
        float c = x0 + w * 0.45f, rx = w * 0.55f;
        // contorno de afuera (sentido del reloj)
        p.moveTo(x0 + 100 * inclina, 0);
        p.lineTo(c, 0);
        p.arcTo(new RectF(c - rx, 0, c + rx, 100), -90, 180, false);
        p.lineTo(x0, 100);
        p.close();
        // ranura de adentro (al revés, para que quede vacía), paralela al lado inclinado
        float arriba = 22, abajo = 78, irx = rx - panza;
        float izqArriba = x0 + (100 - arriba) * inclina + grueso;
        float izqAbajo = x0 + (100 - abajo) * inclina + grueso;
        p.moveTo(izqAbajo, abajo);
        p.lineTo(c, abajo);
        p.arcTo(new RectF(c - irx, arriba, c + irx, abajo), 90, -180, false);
        p.lineTo(izqArriba, arriba);
        p.close();
    }

    // Disco visto de lado con las puntas afiladas (como un ojo)
    static void discoConPuntas(Path p, RectF r) {
        float cy = r.centerY(), k = r.height() / 2 / 0.75f;
        p.moveTo(r.left, cy);
        p.cubicTo(r.left + r.width() * 0.22f, cy - k, r.right - r.width() * 0.22f, cy - k, r.right, cy);
        p.cubicTo(r.right - r.width() * 0.22f, cy + k, r.left + r.width() * 0.22f, cy + k, r.left, cy);
        p.close();
    }

    // Logo "DVD" sacado de la imagen que mandaste (res/drawable-nodpi/logo_dvd.png): blanco con
    // transparencia, así se puede pintar de cualquier color.
    Bitmap mascaraLogo;
    boolean mascaraCargada;

    Bitmap mascaraLogo() {
        if (!mascaraCargada) {
            mascaraCargada = true;
            try { mascaraLogo = android.graphics.BitmapFactory.decodeResource(getResources(), R.drawable.logo_dvd); }
            catch (Exception e) { mascaraLogo = null; }
        }
        return mascaraLogo;
    }

    static RectF rectMascara(Bitmap m) {
        float k = Math.min(220f / m.getWidth(), 110f / m.getHeight());
        float w = m.getWidth() * k, h = m.getHeight() * k;
        return new RectF((220 - w) / 2, (110 - h) / 2, (220 + w) / 2, (110 + h) / 2);
    }

    void drawDvdLogo(Canvas c, int color) {
        Bitmap m = "DVD".equals(textoLogo(Config.actual)) ? mascaraLogo() : null;
        if (m != null) {
            // se acomoda en el espacio del logo (220x110) sin deformarse, y se pinta del color actual
            RectF r = rectMascara(m);
            Paint pm = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            pm.setColorFilter(new android.graphics.PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
            c.drawBitmap(m, null, r, pm);
            return;
        }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        c.drawPath(shapePath(Config.actual), p);
        // "V I D E O" recortado (transparente) dentro del disco
        RectF disc = discRect();
        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        clear.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        clear.setTextSize(19);
        clear.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = clear.getFontMetrics();
        c.drawText("V I D E O", disc.centerX(), disc.centerY() - (fm.ascent + fm.descent) / 2f, clear);
    }

    void drawDisc(Canvas c, int color) {
        RectF outer = new RectF(0, 0, 150, 150);
        float cx = 75, cy = 75;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(blend(color, Color.rgb(225, 230, 240), 0.55f));
        c.drawOval(outer, p);
        int[] hues = {Color.RED, 0xFFFFA500, Color.YELLOW, 0xFF00FF00, Color.CYAN, Color.BLUE, Color.MAGENTA};
        for (int i = 0; i < 14; i++) {
            p.setColor(hues[i % hues.length]);
            p.setAlpha(i % 2 == 0 ? 70 : 25);
            c.drawArc(outer, i * (360f / 14), 360f / 14, true, p);
        }
        p.setColor(Color.WHITE); p.setAlpha(50);
        c.drawArc(outer, 300, 25, true, p);
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1.5f);
        ring.setColor(Color.argb(90, 255, 255, 255));
        for (float r = 30; r < cx - 4; r += 9) c.drawCircle(cx, cy, r, ring);
        p.setColor(Color.argb(200, 240, 240, 245));
        c.drawCircle(cx, cy, 24, p);
        ring.setColor(Color.argb(150, 0, 0, 0)); ring.setStrokeWidth(2.5f);
        c.drawOval(outer, ring);

        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTypeface(Typeface.create(black, Typeface.ITALIC));
        t.setTextSkewX(-0.2f);
        t.setTextAlign(Paint.Align.CENTER);
        t.setTextSize(34);
        String texto = textoLogo(Config.actual);
        float tw = t.measureText(texto);
        if (tw > 110) t.setTextSize(34 * 110 / tw);          // textos largos se achican para caber
        Paint.FontMetrics fm = t.getFontMetrics();
        float base = 38 - (fm.ascent + fm.descent) / 2f;   // centrado en la franja 18..58 como en Windows
        t.setStyle(Paint.Style.STROKE); t.setStrokeWidth(3); t.setColor(Color.argb(160, 0, 0, 0));
        c.drawText(texto, cx, base, t);
        t.setStyle(Paint.Style.FILL); t.setColor(color);
        c.drawText(texto, cx, base, t);

        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawCircle(cx, cy, 10, clear);
    }

    // "¡ESQUINA! #N" en el centro, igual que en Windows (glow de color, borde negro, relleno blanco)
    void drawMessage(Canvas c, Config cfg, double now) {
        if (!(now < msgUntil) || !cfg.mostrarMensajeEsquina) return;
        float t = (float) ((now - msgStart) / (msgUntil - msgStart));
        int a = (int) (255 * Math.min(1f, (1f - t) * 1.6f));
        float pop = 1f + 0.25f * Math.max(0, 1 - t * 6);

        String key = total + "|" + ultima;
        if (!key.equals(msgPathText)) {
            msgPathText = key;
            msgPath = new Path();
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setTypeface(black);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTextSize(70);
            Path a1 = new Path();
            tp.getTextPath("¡ESQUINA! #" + total, 0, ("¡ESQUINA! #" + total).length(), 0, -25, a1);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            tp.setTextSize(30);
            Path a2 = new Path();
            tp.getTextPath(ultima, 0, ultima.length(), 0, 30, a2);
            msgPath.addPath(a1);
            msgPath.addPath(a2);
        }
        RectF bounds = new RectF();
        msgPath.computeBounds(bounds, true);
        float k = Math.min(unidad * 1.2f, getWidth() * 0.9f / Math.max(1, bounds.width())) * pop;

        c.save();
        c.translate(getWidth() / 2f, getHeight() / 2f);
        c.scale(k, k);
        textPaint.setStyle(Paint.Style.STROKE);
        textPaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setColor(msgColor);
        for (int i = 6; i >= 1; i--) {
            textPaint.setAlpha(40 * a / 255);
            textPaint.setStrokeWidth(i * 5);
            c.drawPath(msgPath, textPaint);
        }
        textPaint.setColor(Color.BLACK); textPaint.setAlpha(200 * a / 255); textPaint.setStrokeWidth(5);
        c.drawPath(msgPath, textPaint);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(Color.WHITE); textPaint.setAlpha(a);
        c.drawPath(msgPath, textPaint);
        c.restore();
    }

    // Panel "Esquinas tocadas" arriba a la izquierda, igual que en Windows (solo al tocar esquina)
    void drawHud(Canvas c, Config cfg, double now) {
        if (!(now < msgUntil) || !cfg.mostrarContador) return;
        float t = (float) ((now - msgStart) / (msgUntil - msgStart));
        int a = (int) (255 * Math.min(1f, (1f - t) * 2f));
        float k = density * 0.75f;
        c.save();
        c.translate(0, 16 * density);   // debajo de la barra de estado
        c.scale(k, k);
        RectF r = new RectF(21, 21, 21 + 277, 21 + 162);
        panelPaint.setStyle(Paint.Style.FILL);
        panelPaint.setColor(Color.rgb(15, 15, 20)); panelPaint.setAlpha(170 * a / 255);
        c.drawRoundRect(r, 14, 14, panelPaint);
        panelPaint.setStyle(Paint.Style.STROKE); panelPaint.setStrokeWidth(2);
        panelPaint.setColor(msgColor); panelPaint.setAlpha(120 * a / 255);
        c.drawRoundRect(r, 14, 14, panelPaint);

        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextSize(22);
        textPaint.setColor(Color.WHITE); textPaint.setAlpha(a);
        c.drawText("Esquinas tocadas: " + total, 32, 28 + 24, textPaint);
        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setTextSize(14);
        textPaint.setColor(Color.rgb(220, 220, 220)); textPaint.setAlpha(a);
        String[] lines = {
            "Superior izquierda:  " + supIzq, "Superior derecha:    " + supDer,
            "Inferior izquierda:  " + infIzq, "Inferior derecha:    " + infDer, "Última: " + ultima};
        for (int i = 0; i < lines.length; i++) c.drawText(lines[i], 34, 66 + 14 + i * 18.6f, textPaint);
        c.restore();
    }

    static int blend(int a, int b, float k) {
        return Color.rgb(
            (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * k),
            (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * k),
            (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k));
    }
}

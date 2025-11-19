import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mecanismo anti-loop optimizado que distingue entre tipos de eventos.
 * Evita sincronización circular infinita mientras permite modificaciones legítimas.
 */
public class AntiLoop {
    
    /**
     * Clase interna para almacenar información del evento
     */
    private static class EventInfo {
        final String action;
        final long timestamp;
        
        EventInfo(String action, long timestamp) {
            this.action = action;
            this.timestamp = timestamp;
        }
    }
    
    // Almacena información del último evento de cada archivo
    private static final Map<String, EventInfo> recentEvents = new ConcurrentHashMap<>();
    
    // Ventana de tiempo para ignorar el MISMO tipo de evento
    private static final long IGNORE_SAME_EVENT_MS = 2000; // Aumentado a 2 segundos
    
    // Ventana muy corta para permitir eventos diferentes (CREATE -> MODIFY)
    private static final long IGNORE_DIFFERENT_EVENT_MS = 800; // Aumentado a 800ms
    
    /**
     * Marcar que un archivo fue recibido/enviado con una acción específica.
     * @param relativePath ruta relativa del archivo
     * @param action tipo de acción: CREATE, MODIFY, DELETE
     */
    public static void markReceived(String relativePath, String action) {
        String normalized = normalizePathForComparison(relativePath);
        long timestamp = System.currentTimeMillis();
        recentEvents.put(normalized, new EventInfo(action, timestamp));
        System.out.println("[AntiLoop] Marcado: " + action + " → " + normalized);
    }
    
    /**
     * Verificar si un evento debe ser ignorado basándose en el historial reciente.
     * @param relativePath ruta relativa del archivo
     * @param action tipo de acción actual
     * @return true si debe ignorarse, false si debe procesarse
     */
    public static boolean shouldIgnore(String relativePath, String action) {
        String normalized = normalizePathForComparison(relativePath);
        EventInfo lastEvent = recentEvents.get(normalized);
        
        // Si no hay evento previo, no ignorar
        if (lastEvent == null) {
            return false;
        }
        
        long now = System.currentTimeMillis();
        long elapsed = now - lastEvent.timestamp;
        
        // 🔥 CASO ESPECIAL: CREATE seguido de MODIFY es normal, permitir más fácilmente
        if (lastEvent.action.equals("CREATE") && action.equals("MODIFY")) {
            // Solo ignorar si es MUY reciente (< 300ms)
            if (elapsed < 300) {
                System.out.println("[AntiLoop] ⊗ IGNORANDO: " + action + " → " + normalized + 
                                 " (justo después de CREATE, hace " + elapsed + "ms)");
                return true;
            }
            // Si pasó > 300ms, es probablemente una modificación legítima
            recentEvents.remove(normalized);
            return false;
        }
        
        // Determinar la ventana de tiempo según si es el mismo evento o diferente
        long windowMs;
        if (lastEvent.action.equals(action)) {
            // Mismo tipo de evento (ej: MODIFY -> MODIFY)
            windowMs = IGNORE_SAME_EVENT_MS;
        } else {
            // Evento diferente (ej: DELETE -> CREATE)
            windowMs = IGNORE_DIFFERENT_EVENT_MS;
        }
        
        // Si está dentro de la ventana, IGNORAR
        if (elapsed < windowMs) {
            System.out.println("[AntiLoop] ⊗ IGNORANDO: " + action + " → " + normalized + 
                             " (último: " + lastEvent.action + " hace " + elapsed + "ms, ventana: " + windowMs + "ms)");
            return true;
        }
        
        // Ya pasó el tiempo, eliminar y NO ignorar
        recentEvents.remove(normalized);
        System.out.println("[AntiLoop] ✓ Procesando: " + action + " → " + normalized + 
                         " (último: " + lastEvent.action + " hace " + elapsed + "ms)");
        return false;
    }
    
    /**
     * Normaliza rutas para comparación consistente entre Windows y Linux
     */
    private static String normalizePathForComparison(String path) {
        // Convertir todas las barras invertidas a barras normales
        String normalized = path.replace('\\', '/');
        
        // Remover espacios al inicio y final
        normalized = normalized.trim();
        
        // Convertir a minúsculas para comparación case-insensitive
        normalized = normalized.toLowerCase();
        
        return normalized;
    }
    
    /**
     * Limpiar entradas antiguas del mapa (llamar periódicamente para evitar memory leaks)
     */
    public static void cleanup() {
        long now = System.currentTimeMillis();
        int removed = 0;
        for (Map.Entry<String, EventInfo> entry : recentEvents.entrySet()) {
            if (now - entry.getValue().timestamp > IGNORE_SAME_EVENT_MS * 3) {
                recentEvents.remove(entry.getKey());
                removed++;
            }
        }
        if (removed > 0) {
            System.out.println("[AntiLoop] Limpieza: " + removed + " entradas antiguas eliminadas");
        }
    }
    
    /**
     * Obtener información de debug del estado actual
     */
    public static void printStatus() {
        System.out.println("[AntiLoop] Estado actual: " + recentEvents.size() + " archivos en seguimiento");
        long now = System.currentTimeMillis();
        for (Map.Entry<String, EventInfo> entry : recentEvents.entrySet()) {
            long elapsed = now - entry.getValue().timestamp;
            System.out.println("  - " + entry.getKey() + " [" + entry.getValue().action + "] (hace " + elapsed + "ms)");
        }
    }
}
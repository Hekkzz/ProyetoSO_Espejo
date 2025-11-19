import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.Files;

/**
 * Programa principal Linux que monitorea cambios locales
 * y los envía a Windows.
 */
public class FileWatcherLinux {
    
    private static final String ROOT_DIR = "/home/oem/mirror_folder";
    
    public static void main(String[] args) {
        System.out.println("╔═══════════════════════════════════════════╗");
        System.out.println("║  FILE WATCHER LINUX                       ║");
        System.out.println("║  Monitoreando: " + ROOT_DIR);
        System.out.println("╚═══════════════════════════════════════════╝\n");
        
        try {
            Path root = Paths.get(ROOT_DIR);
            
            // Verificar/crear carpeta
            if (!Files.exists(root)) {
                Files.createDirectories(root);
                System.out.println("✓ Carpeta creada: " + ROOT_DIR + "\n");
            }
            
            // Crear watcher con listener que envía a Windows
            FileWatcher watcher = new FileWatcher(root, (action, fullPath, relativePath) -> {
                String path = relativePath.toString();
                
                // 🔥 VERIFICAR ANTI-LOOP ANTES DE ENVIAR (con tipo de acción)
                if (AntiLoop.shouldIgnore(path, action)) {
                    System.out.println("⊗ Ignorado (anti-loop): " + action + " → " + path);
                    return;
                }
                
                System.out.println("→ Evento detectado: " + action + " → " + path);
                
                // Enviar a Windows
                FileSenderLinux.send(action, fullPath, relativePath);
                
                // 🔥 MARCAR COMO "ENVIADO" DESPUÉS de enviar exitosamente
                AntiLoop.markReceived(path, action);
            });
            
            System.out.println("✓ FileWatcher iniciado");
            System.out.println("✓ Enviando cambios a Windows (192.168.100.97:6000)\n");
            System.out.println("Presiona Ctrl+C para detener...\n");
            
            // Procesar eventos indefinidamente
            watcher.processEvents();
            
        } catch (Exception e) {
            System.err.println("✗ Error iniciando FileWatcher: " + e.getMessage());
            e.printStackTrace();
        }
    }
}

import java.io.*;
import java.net.*;
import java.nio.file.*;

/**
 * Servidor Linux que recibe cambios desde Windows.
 * Puerto: 5000
 */
public class Server {
    private static final int PORT = 5000;
    private static final String ROOT_DIR = "/home/oem/mirror_folder";
    
    public static void main(String[] args) {
        System.out.println("╔═══════════════════════════════════════════╗");
        System.out.println("║  SERVIDOR LINUX - Sistema Espejo         ║");
        System.out.println("║  Escuchando en puerto: " + PORT + "              ║");
        System.out.println("╚═══════════════════════════════════════════╝\n");
        
        // Verificar/crear carpeta
        try {
            Path root = Paths.get(ROOT_DIR);
            if (!Files.exists(root)) {
                Files.createDirectories(root);
                System.out.println("✓ Carpeta creada: " + ROOT_DIR);
            }
        } catch (Exception e) {
            System.err.println("✗ Error creando carpeta: " + e.getMessage());
            return;
        }
        
        try (ServerSocket server = new ServerSocket(PORT)) {
            System.out.println("✓ Servidor iniciado correctamente\n");
            
            while (true) {
                Socket socket = server.accept();
                System.out.println("\n← Cliente conectado: " + socket.getInetAddress());
                
                // Manejar cliente en el mismo hilo (o usar threads si necesitas concurrencia)
                handleClient(socket);
            }
        } catch (Exception e) {
            System.err.println("✗ Error en servidor: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    private static void handleClient(Socket socket) {
        try {
            BufferedReader in = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), "UTF-8")
            );
            
            // 1) Leer cabecera: ACTION|relativePath|filesize
            String header = in.readLine();
            if (header == null) {
                System.err.println("✗ Header vacío recibido");
                return;
            }
            
            System.out.println("  Header: " + header);
            String[] parts = header.split("\\|");
            
            if (parts.length < 3) {
                System.err.println("✗ Header malformado: " + header);
                return;
            }
            
            String action = parts[0];
            String relativePath = parts[1];
            long filesize = Long.parseLong(parts[2]);
            
            Path fullPath = Paths.get(ROOT_DIR, relativePath);
            
            // 2) Procesar según la acción
            switch (action) {
                case "CREATE":
                case "MODIFY":
                    // Recibir archivo PRIMERO
                    receiveFile(socket.getInputStream(), fullPath, filesize);
                    System.out.println("  ✓ Archivo guardado: " + fullPath);
                    
                    // 🔥 MARCAR COMO RECIBIDO DESPUÉS DE ESCRIBIR
                    // Esperar un poco para asegurar que el archivo esté completamente escrito
                    Thread.sleep(100);
                    AntiLoop.markReceived(relativePath, action);
                    break;
                    
                case "DELETE":
                    // Eliminar archivo PRIMERO
                    boolean deleted = Files.deleteIfExists(fullPath);
                    if (deleted) {
                        System.out.println("  ✓ Archivo eliminado: " + fullPath);
                    }
                    
                    // 🔥 MARCAR COMO RECIBIDO DESPUÉS DE ELIMINAR
                    Thread.sleep(100);
                    AntiLoop.markReceived(relativePath, action);
                    break;
                    
                default:
                    System.err.println("  ✗ Acción desconocida: " + action);
            }
            
            // Registrar en bitácora
            logAction(action, relativePath, filesize);
            
            socket.close();
            
        } catch (Exception e) {
            System.err.println("✗ Error procesando cliente: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * Recibe exactamente 'filesize' bytes y los escribe en 'fullPath'
     */
    private static void receiveFile(InputStream in, Path fullPath, long filesize) throws IOException {
        // Crear directorios padres si no existen
        Files.createDirectories(fullPath.getParent());
        
        System.out.println("  📥 Recibiendo " + filesize + " bytes...");
        
        // Escribir archivo
        try (OutputStream out = Files.newOutputStream(fullPath)) {
            byte[] buffer = new byte[8192];
            long remaining = filesize;
            long totalReceived = 0;
            
            while (remaining > 0) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read == -1) {
                    System.err.println("  ⚠ Conexión cerrada prematuramente. Faltan " + remaining + " bytes");
                    break;
                }
                out.write(buffer, 0, read);
                remaining -= read;
                totalReceived += read;
            }
            
            out.flush();
            
            if (remaining > 0) {
                System.err.println("  ✗ Advertencia: archivo incompleto (recibidos " + totalReceived + " de " + filesize + " bytes)");
            } else {
                System.out.println("  ✓ Recibidos " + totalReceived + " bytes correctamente");
            }
        }
        
        // Verificar el tamaño final del archivo
        long finalSize = Files.size(fullPath);
        if (finalSize != filesize) {
            System.err.println("  ⚠ Advertencia: tamaño final " + finalSize + " bytes, esperados " + filesize + " bytes");
        }
    }
    
    /**
     * Registra cada acción en un archivo de log (bitácora)
     */
    private static void logAction(String action, String path, long size) {
        try (PrintWriter log = new PrintWriter(new FileWriter("server_log.txt", true))) {
            String timestamp = java.time.LocalDateTime.now().toString();
            log.println(timestamp + " | " + action + " | " + path + " | " + size + " bytes");
        } catch (IOException e) {
            System.err.println("✗ Error escribiendo log: " + e.getMessage());
        }
    }
}

import java.io.*;
import java.net.*;
import java.nio.file.*;

/**
 * Clase que envía cambios desde Linux hacia Windows.
 * Conecta al puerto 6000 de Windows.
 */
public class FileSenderLinux {
    
    private static final String SERVER_WINDOWS_IP = "192.168.100.97";
    private static final int PORT = 6000;
    private static final int TIMEOUT_MS = 5000; // 5 segundos
    
    /**
     * Envía un cambio (CREATE/MODIFY/DELETE) a Windows.
     * 
     * @param action Tipo de acción: CREATE, MODIFY, DELETE
     * @param fullPath Ruta completa del archivo local
     * @param relativePath Ruta relativa para sincronización
     */
    public static void send(String action, Path fullPath, Path relativePath) {
        Socket socket = null;
        OutputStream out = null;
        InputStream is = null;
        
        try {
            // Calcular tamaño del archivo
            long size = 0;
            if (!action.equals("DELETE")) {
                if (Files.exists(fullPath) && Files.isRegularFile(fullPath)) {
                    // Esperar a que el archivo se estabilice
                    long prevSize = -1;
                    int attempts = 0;
                    while (attempts < 10) {
                        size = Files.size(fullPath);
                        if (size == prevSize) {
                            break;
                        }
                        prevSize = size;
                        Thread.sleep(50);
                        attempts++;
                    }
                } else {
                    System.err.println("  ⚠ Archivo no existe o no es regular: " + fullPath);
                    return;
                }
            }
            
            // Normalizar ruta
            String normalizedPath = relativePath.toString().replace('\\', '/');
            
            // Conectar a Windows
            socket = new Socket();
            socket.connect(new InetSocketAddress(SERVER_WINDOWS_IP, PORT), TIMEOUT_MS);
            socket.setSoTimeout(10000);
            socket.setTcpNoDelay(true); // Enviar inmediatamente
            
            out = socket.getOutputStream();
            
            // Enviar cabecera: ACTION|relativePath|filesize\n
            String header = action + "|" + normalizedPath + "|" + size + "\n";
            out.write(header.getBytes("UTF-8"));
            out.flush();
            
            System.out.println("  ✓ Header enviado: " + header.trim());
            
            // Si hay contenido, enviarlo
            if (size > 0) {
                is = Files.newInputStream(fullPath);
                byte[] buffer = new byte[8192];
                int read;
                long sent = 0;
                
                while ((read = is.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    sent += read;
                }
                
                out.flush();
                
                if (sent != size) {
                    System.err.println("  ⚠ Advertencia: enviados " + sent + " bytes de " + size);
                } else {
                    System.out.println("  ✓ Enviado completo: " + action + " → " + normalizedPath + " (" + sent + " bytes)");
                }
            } else {
                System.out.println("  ✓ Enviado: " + action + " → " + normalizedPath + " (sin contenido)");
            }
            
            // 🔥 CRÍTICO: Cerrar el canal de salida antes de cerrar socket
            socket.shutdownOutput();
            
            // Esperar para asegurar entrega
            Thread.sleep(200);
            
        } catch (SocketTimeoutException e) {
            System.err.println("  ✗ Timeout conectando a Windows: " + e.getMessage());
        } catch (ConnectException e) {
            System.err.println("  ✗ No se pudo conectar a Windows (¿está corriendo?): " + e.getMessage());
        } catch (Exception e) {
            System.err.println("  ✗ Error enviando a Windows: " + e.getMessage());
            e.printStackTrace();
        } finally {
            // Cerrar recursos en orden
            try {
                if (is != null) is.close();
            } catch (IOException ignored) {}
            
            try {
                if (out != null) out.close();
            } catch (IOException ignored) {}
            
            try {
                if (socket != null && !socket.isClosed()) {
                    socket.close();
                }
            } catch (IOException ignored) {}
        }
    }
}

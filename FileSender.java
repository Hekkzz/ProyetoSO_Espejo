package networking;

import java.io.*;
import java.net.*;
import java.nio.file.Path;
import java.nio.file.Files;

/**
 * Envía cambios de archivos desde Windows hacia Linux.
 * Conecta al puerto 5000 de Linux.
 */
public class FileSender {
    private final String serverIp;
    private final int serverPort;
    private final Path localRoot;
    
    public FileSender(String serverIp, int serverPort, Path localRoot) {
        this.serverIp = serverIp;
        this.serverPort = serverPort;
        this.localRoot = localRoot;
    }
    
    /**
     * Envía un cambio: header + (si corresponde) bytes del archivo
     * header = ACTION|relativePath|filesize\n
     */
    public void sendChange(String action, Path fullPath, Path relativePath) {
        Socket socket = null;
        OutputStream out = null;
        InputStream fis = null;
        
        try {
            long filesize = 0;
            
            // Para archivos que no son DELETE, verificar y esperar a que estén listos
            if (!"DELETE".equals(action)) {
                if (!Files.exists(fullPath)) {
                    System.err.println("⚠ Archivo no existe: " + fullPath);
                    Thread.sleep(200);
                    if (!Files.exists(fullPath)) {
                        System.err.println("✗ Archivo no existe después de espera: " + fullPath);
                        return;
                    }
                }
                
                if (!Files.isRegularFile(fullPath)) {
                    System.out.println("⊗ No es archivo regular: " + fullPath);
                    return;
                }
                
                // Esperar a que el archivo esté completamente escrito
                long prevSize = -1;
                int attempts = 0;
                while (attempts < 10) {
                    filesize = Files.size(fullPath);
                    if (filesize == prevSize) {
                        break;
                    }
                    prevSize = filesize;
                    Thread.sleep(50);
                    attempts++;
                }
                
                System.out.println("📤 Preparando envío: " + relativePath + " (" + filesize + " bytes)");
            }
            
            // Conectar al servidor
            socket = new Socket();
            socket.connect(new InetSocketAddress(serverIp, serverPort), 5000);
            socket.setSoTimeout(10000); // 10 segundos timeout
            socket.setTcpNoDelay(true); // Enviar inmediatamente sin buffering TCP
            
            out = socket.getOutputStream();
            
            // Enviar header: ACTION|relativePath|filesize\n
            String header = String.format("%s|%s|%d\n", 
                action, 
                relativePath.toString().replace('\\','/'), 
                filesize);
            out.write(header.getBytes("UTF-8"));
            out.flush();
            
            System.out.println("  ✓ Header enviado: " + header.trim());
            
            // Si hay contenido, enviarlo
            if (filesize > 0) {
                fis = Files.newInputStream(fullPath);
                byte[] buffer = new byte[8192];
                int read;
                long totalSent = 0;
                
                while ((read = fis.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    totalSent += read;
                }
                
                out.flush();
                
                if (totalSent != filesize) {
                    System.err.println("⚠ Advertencia: enviados " + totalSent + " bytes de " + filesize);
                } else {
                    System.out.println("✓ Enviado completo: " + action + " → " + relativePath + " (" + totalSent + " bytes)");
                }
            } else {
                System.out.println("✓ Enviado: " + action + " → " + relativePath + " (sin contenido)");
            }
            
            // 🔥 CRÍTICO: Cerrar el canal de salida ANTES de cerrar el socket
            // Esto envía EOF al servidor indicando que terminamos de enviar
            socket.shutdownOutput();
            
            // Pequeña espera para asegurar que los datos lleguen
            Thread.sleep(200);
            
        } catch (SocketTimeoutException e) {
            System.err.println("✗ Timeout: " + e.getMessage());
        } catch (ConnectException e) {
            System.err.println("✗ No se pudo conectar al servidor: " + e.getMessage());
        } catch (IOException e) {
            System.err.println("✗ Error al enviar " + relativePath + ": " + e.getMessage());
        } catch (InterruptedException e) {
            System.err.println("✗ Interrumpido: " + e.getMessage());
            Thread.currentThread().interrupt();
        } finally {
            // Cerrar recursos en orden inverso
            try {
                if (fis != null) fis.close();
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
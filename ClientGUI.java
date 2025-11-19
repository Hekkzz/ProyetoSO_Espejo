
import networking.FileSender;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import javax.swing.*;
import java.awt.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ClientGUI extends JFrame {

    private JButton btnStart;
    private JButton btnStop;
    private JLabel lblStatus;
    private JTextArea txtNotifications;
    private JList<String> listFiles;
    private DefaultListModel<String> listModel;

    private FileWatcher watcher;
    private Thread watcherThread;
    private ServerWindows serverWindows;

    // Configuración del cliente
    private static final String SERVER_IP = "192.168.100.103"; // IP de Linux
    private static final int SERVER_PORT = 5000; // Puerto del servidor Linux
    private static final String LOCAL_FOLDER = "C:\\mirror_folder"; // SIN DOBLE BARRA

    // Executor para actualizar GUI sin bloquearla
    ExecutorService guiExecutor = Executors.newSingleThreadExecutor();

    public ClientGUI() {
        setTitle("Sistema de Sincronización – Windows Client");
        setSize(750, 500);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        initComponents();
    }

    // ==========================================================
    //   SERVIDOR WINDOWS INTEGRADO (Recibe de Linux)
    // ==========================================================
    class ServerWindows extends Thread {
        private boolean running = true;
        private ServerSocket server;

        public void run() {
            try {
                server = new ServerSocket(6000); // Puerto donde Windows recibe de Linux
                notifyGUI("✓ Servidor Windows escuchando en puerto 6000...");

                while (running) {
                    Socket socket = server.accept();
                    notifyGUI("← Conexión entrante desde Linux");
                    handleClient(socket);
                }
            } catch (SocketException e) {
                if (running) {
                    notifyGUI("✗ Error servidor Windows: " + e.getMessage());
                }
            } catch (Exception e) {
                if (running) {
                    notifyGUI("✗ Error servidor Windows: " + e.getMessage());
                    e.printStackTrace();
                }
            }
        }

        private void handleClient(Socket socket) {
            try {
                BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), "UTF-8")
                );

                // Leer cabecera: ACTION|relativePath|filesize
                String header = in.readLine();
                if (header == null) {
                    notifyGUI("✗ Header vacío recibido");
                    return;
                }
                
                notifyGUI("Header recibido: " + header);
                String[] parts = header.split("\\|");
                
                if (parts.length < 3) {
                    notifyGUI("✗ Header malformado: " + header);
                    return;
                }

                String action = parts[0];
                String relativePath = parts[1];
                long size = Long.parseLong(parts[2]);

                Path fullPath = Paths.get(LOCAL_FOLDER, relativePath);

                switch (action) {
                    case "CREATE":
                    case "MODIFY":
                        // Recibir archivo PRIMERO
                        receiveFile(socket.getInputStream(), fullPath, size);
                        updateFilesList(relativePath);
                        notifyGUI("✓ Recibido desde Linux: " + relativePath);
                        
                        // 🔥 MARCAR COMO RECIBIDO DESPUÉS DE ESCRIBIR
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                        }
                        AntiLoop.markReceived(relativePath, action);
                        break;

                    case "DELETE":
                        // Eliminar archivo PRIMERO
                        Files.deleteIfExists(fullPath);
                        removeFileFromList(relativePath);
                        notifyGUI("✓ Eliminado desde Linux: " + relativePath);
                        
                        // 🔥 MARCAR COMO RECIBIDO DESPUÉS DE ELIMINAR
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                        }
                        AntiLoop.markReceived(relativePath, action);
                        break;
                }

                socket.close();
            } catch (Exception e) {
                notifyGUI("✗ Error recibiendo archivo: " + e.getMessage());
                e.printStackTrace();
            }
        }

        private void receiveFile(InputStream in, Path path, long size) throws Exception {
            // Crear directorios si no existen
            Files.createDirectories(path.getParent());
            
            notifyGUI("  📥 Recibiendo " + size + " bytes...");
            
            // Recibir exactamente 'size' bytes
            try (OutputStream out = Files.newOutputStream(path)) {
                byte[] buffer = new byte[8192];
                long remaining = size;
                long totalReceived = 0;

                while (remaining > 0) {
                    int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                    if (read == -1) break;
                    out.write(buffer, 0, read);
                    remaining -= read;
                    totalReceived += read;
                }
                
                out.flush();
                
                if (remaining > 0) {
                    notifyGUI("  ✗ Archivo incompleto (recibidos " + totalReceived + " de " + size + " bytes)");
                } else {
                    notifyGUI("  ✓ Recibidos " + totalReceived + " bytes correctamente");
                }
            }
            
            // Verificar tamaño final
            long finalSize = Files.size(path);
            if (finalSize != size) {
                notifyGUI("  ⚠ Tamaño final " + finalSize + " bytes, esperados " + size + " bytes");
            }
        }

        public void stopServer() {
            running = false;
            try {
                if (server != null && !server.isClosed()) {
                    server.close();
                }
            } catch (Exception ignored) {}
        }
    }

    // ==========================================================
    //   COMPONENTES GUI
    // ==========================================================
    private void initComponents() {
        JPanel topPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));

        btnStart = new JButton("Iniciar Sincronización");
        btnStop = new JButton("Detener Sincronización");
        btnStop.setEnabled(false);

        lblStatus = new JLabel("Estado: Detenido");
        lblStatus.setForeground(Color.RED);
        lblStatus.setFont(new Font("Arial", Font.BOLD, 14));

        topPanel.add(btnStart);
        topPanel.add(btnStop);
        topPanel.add(Box.createHorizontalStrut(20));
        topPanel.add(lblStatus);

        listModel = new DefaultListModel<>();
        listFiles = new JList<>(listModel);
        JScrollPane scrollFiles = new JScrollPane(listFiles);
        scrollFiles.setBorder(BorderFactory.createTitledBorder("Archivos Sincronizados"));

        txtNotifications = new JTextArea();
        txtNotifications.setEditable(false);
        txtNotifications.setFont(new Font("Courier New", Font.PLAIN, 12));
        JScrollPane scrollNotifications = new JScrollPane(txtNotifications);
        scrollNotifications.setBorder(BorderFactory.createTitledBorder("Log de Eventos"));

        setLayout(new BorderLayout());
        add(topPanel, BorderLayout.NORTH);

        JPanel centerPanel = new JPanel(new GridLayout(1, 2, 10, 10));
        centerPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        centerPanel.add(scrollFiles);
        centerPanel.add(scrollNotifications);

        add(centerPanel, BorderLayout.CENTER);

        btnStart.addActionListener(e -> startSync());
        btnStop.addActionListener(e -> stopSync());
    }

    // ==========================================================
    //   FUNCIONES PARA GUI
    // ==========================================================
    private void notifyGUI(String msg) {
        guiExecutor.execute(() -> {
            txtNotifications.append("[" + java.time.LocalTime.now() + "] " + msg + "\n");
            txtNotifications.setCaretPosition(txtNotifications.getDocument().getLength());
        });
    }

    private void updateFilesList(String path) {
        guiExecutor.execute(() -> {
            if (!listModel.contains(path)) {
                listModel.addElement(path);
            }
        });
    }

    private void removeFileFromList(String path) {
        guiExecutor.execute(() -> listModel.removeElement(path));
    }

    private void loadExistingFiles() {
        try {
            Path root = Paths.get(LOCAL_FOLDER);
            if (Files.exists(root)) {
                Files.walk(root)
                    .filter(Files::isRegularFile)
                    .forEach(p -> {
                        String relative = root.relativize(p).toString();
                        updateFilesList(relative);
                    });
                notifyGUI("✓ Archivos existentes cargados");
            }
        } catch (Exception e) {
            notifyGUI("✗ Error cargando archivos existentes: " + e.getMessage());
        }
    }

    // ==========================================================
    //   INICIAR SINCRONIZACIÓN
    // ==========================================================
    private void startSync() {
        try {
            // Verificar/crear carpeta
            Path root = Paths.get(LOCAL_FOLDER);
            if (!Files.exists(root)) {
                Files.createDirectories(root);
                notifyGUI("✓ Carpeta creada: " + LOCAL_FOLDER);
            }

            // Cargar archivos existentes en la lista
            loadExistingFiles();

            // ---- Iniciar servidor Windows (recibe de Linux) ----
            serverWindows = new ServerWindows();
            serverWindows.start();

            // ---- Cliente Windows (envía a Linux) ----
            FileSender sender = new FileSender(SERVER_IP, SERVER_PORT, root);

            watcher = new FileWatcher(root, (action, fullPath, relativePath) -> {
                String rel = relativePath.toString();

                // 🔥 VERIFICAR ANTI-LOOP ANTES DE ENVIAR (con tipo de acción)
                if (AntiLoop.shouldIgnore(rel, action)) {
                    notifyGUI("⊗ Ignorado (anti-loop): " + action + " → " + rel);
                    return;
                }

                notifyGUI("→ Evento detectado: " + action + " → " + rel);

                // Actualizar GUI
                switch (action) {
                    case "CREATE":
                    case "MODIFY":
                        updateFilesList(rel);
                        break;
                    case "DELETE":
                        removeFileFromList(rel);
                        break;
                }

                // Enviar al servidor Linux
                sender.sendChange(action, fullPath, relativePath);
                
                // 🔥 MARCAR COMO "ENVIADO" DESPUÉS de enviar exitosamente
                AntiLoop.markReceived(rel, action);
            });

            watcherThread = new Thread(() -> watcher.processEvents());
            watcherThread.start();

            lblStatus.setText("Estado: ✓ Ejecutándose");
            lblStatus.setForeground(new Color(0, 150, 0));

            btnStart.setEnabled(false);
            btnStop.setEnabled(true);

            notifyGUI("═══════════════════════════════════════");
            notifyGUI("✓ SINCRONIZACIÓN INICIADA (Windows ↔ Linux)");
            notifyGUI("═══════════════════════════════════════");

        } catch (Exception e) {
            notifyGUI("✗ ERROR al iniciar: " + e.getMessage());
            e.printStackTrace();
        }
    }

    // ==========================================================
    //   DETENER SINCRONIZACIÓN
    // ==========================================================
    private void stopSync() {
        try {
            if (watcher != null) {
                watcher.stop();
            }
            if (watcherThread != null) {
                watcherThread.interrupt();
            }
            if (serverWindows != null) {
                serverWindows.stopServer();
            }

            lblStatus.setText("Estado: ✗ Detenido");
            lblStatus.setForeground(Color.RED);

            btnStart.setEnabled(true);
            btnStop.setEnabled(false);

            notifyGUI("═══════════════════════════════════════");
            notifyGUI("✗ SINCRONIZACIÓN DETENIDA");
            notifyGUI("═══════════════════════════════════════");

        } catch (Exception e) {
            notifyGUI("✗ ERROR al detener: " + e.getMessage());
            e.printStackTrace();
        }
    }

    // ==========================================================
    //   MAIN
    // ==========================================================
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {}
            new ClientGUI().setVisible(true);
        });
    }
}
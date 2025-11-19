import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;

/**
 * Monitorea cambios en un directorio de forma recursiva.
 * Detecta CREATE, MODIFY y DELETE de archivos y carpetas.
 */
public class FileWatcher {

    public interface ChangeListener {
        void onChange(String action, Path fullPath, Path relativePath);
    }

    private final WatchService watcher;
    private final Map<WatchKey, Path> keys = new HashMap<>();
    private final Path root;
    private final ChangeListener listener;
    private final ScheduledExecutorService debounceExecutor = Executors.newSingleThreadScheduledExecutor();
    private final Map<Path, ScheduledFuture<?>> debounceMap = new ConcurrentHashMap<>();
    
    // 🔥 Mapa para rastrear tamaños de archivos y evitar eventos de solo metadatos
    private final Map<Path, Long> fileSizes = new ConcurrentHashMap<>();

    public FileWatcher(Path root, ChangeListener listener) throws IOException {
        this.root = root;
        this.listener = listener;
        this.watcher = FileSystems.getDefault().newWatchService();
        registerAll(root);
        
        // Inicializar tamaños de archivos existentes
        loadExistingFileSizes();
    }
    
    /**
     * Carga los tamaños de archivos existentes para detectar cambios reales
     */
    private void loadExistingFileSizes() {
        try {
            Files.walk(root)
                .filter(Files::isRegularFile)
                .forEach(path -> {
                    try {
                        fileSizes.put(path, Files.size(path));
                    } catch (IOException ignored) {}
                });
        } catch (IOException e) {
            System.err.println("Error cargando tamaños existentes: " + e.getMessage());
        }
    }

    /**
     * Registra un directorio para monitoreo
     */
    private void register(Path dir) throws IOException {
        WatchKey key = dir.register(watcher,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE,
                StandardWatchEventKinds.ENTRY_MODIFY);
        keys.put(key, dir);
    }

    /**
     * Registra recursivamente todos los subdirectorios
     */
    private void registerAll(final Path start) throws IOException {
        if (!Files.exists(start)) return;
        
        Files.walkFileTree(start, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                register(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Procesa eventos del sistema de archivos indefinidamente
     */
    public void processEvents() {
        System.out.println("FileWatcher: monitoring " + root.toAbsolutePath());

        for (;;) {
            WatchKey key;

            try {
                key = watcher.take();
            } catch (InterruptedException e) {
                // Hilo interrumpido -> terminar limpio
                Thread.currentThread().interrupt();
                break;
            } catch (ClosedWatchServiceException e) {
                // Service cerrado -> terminar sin error
                System.out.println("WatchService cerrado.");
                break;
            }

            Path dir = keys.get(key);
            if (dir == null) {
                key.reset();
                continue;
            }

            for (WatchEvent<?> event : key.pollEvents()) {
                WatchEvent.Kind<?> kind = event.kind();

                // Ignorar overflow events
                if (kind == StandardWatchEventKinds.OVERFLOW) {
                    continue;
                }

                @SuppressWarnings("unchecked")
                Path name = ((WatchEvent<Path>) event).context();
                Path child = dir.resolve(name);
                Path relative = root.relativize(child);

                // Si se creó un directorio, registrarlo para recursividad
                if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
                    try {
                        if (Files.isDirectory(child)) {
                            registerAll(child);
                        }
                    } catch (IOException ex) {
                        ex.printStackTrace();
                    }
                }

                // Debounce: cancelar evento previo y programar nuevo
                ScheduledFuture<?> prev = debounceMap.get(child);
                if (prev != null) prev.cancel(false);

                ScheduledFuture<?> future = debounceExecutor.schedule(() -> {
                    try {
                        String action;
                        
                        if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
                            action = "CREATE";
                            // Registrar tamaño del nuevo archivo
                            if (Files.exists(child) && Files.isRegularFile(child)) {
                                fileSizes.put(child, Files.size(child));
                            }
                        } else if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
                            action = "DELETE";
                            // Eliminar tamaño del archivo
                            fileSizes.remove(child);
                        } else {
                            // MODIFY: Verificar si realmente cambió el contenido
                            if (!Files.exists(child) || !Files.isRegularFile(child)) {
                                return; // Archivo ya no existe o no es regular
                            }
                            
                            long currentSize = Files.size(child);
                            Long previousSize = fileSizes.get(child);
                            
                            // 🔥 FILTRAR eventos MODIFY sin cambio real de contenido
                            if (previousSize != null && previousSize == currentSize && currentSize == 0) {
                                // Evento de solo metadatos en archivo vacío - IGNORAR
                                return;
                            }
                            
                            action = "MODIFY";
                            fileSizes.put(child, currentSize);
                        }

                        listener.onChange(action, child.toAbsolutePath(), relative);
                        
                    } catch (IOException e) {
                        System.err.println("Error procesando evento: " + e.getMessage());
                    } finally {
                        debounceMap.remove(child);
                    }
                }, 500, TimeUnit.MILLISECONDS);

                debounceMap.put(child, future);
            }

            boolean valid = key.reset();
            if (!valid) {
                keys.remove(key);
                if (keys.isEmpty()) break;
            }
        }
    }

    /**
     * Detiene el monitoreo y libera recursos
     */
    public void stop() throws IOException {
        debounceExecutor.shutdownNow();
        watcher.close();
    }
}
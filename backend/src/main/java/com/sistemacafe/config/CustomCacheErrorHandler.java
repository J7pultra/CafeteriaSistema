package com.sistemacafe.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.lang.NonNull;

/**
 * Manejador resiliente de errores de caché ({@link CacheErrorHandler}) integrado con Spring Cache
 * y Redis para garantizar alta disponibilidad mediante patrón {@code fail-open} (degradación elegante).
 *
 * <p>Cuando Redis experimenta caídas temporales, timeouts de red o incompatibilidades de serialización
 * JSON en operaciones declarativas {@code @Cacheable} o {@code @CacheEvict}, este componente intercepta
 * la excepción, emite una traza de advertencia y permite que la ejecución continúe directamente contra
 * la base de datos relacional sin devolver errores 500 al cliente.
 */
public class CustomCacheErrorHandler implements CacheErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(CustomCacheErrorHandler.class);

    /**
     * Maneja fallos ocurridos al consultar una entrada cacheada (ej. en métodos {@code @Cacheable}).
     *
     * @param exception excepción de tiempo de ejecución lanzada por el proveedor de caché
     * @param cache instancia de caché afectada (por ejemplo {@code products} o {@code dashboard_metrics})
     * @param key clave buscada en Redis
     */
    @Override
    public void handleCacheGetError(@NonNull RuntimeException exception, @NonNull Cache cache, @NonNull Object key) {
        // Registrar advertencia y permitir que Spring invoque el método de servicio real contra la base de datos.
        log.warn("Error al recuperar clave '{}' de la caché '{}'. Procediendo con fallback directo a BD: {}",
                key, cache.getName(), exception.getMessage());
    }

    /**
     * Maneja fallos al almacenar el resultado de un método en caché.
     *
     * @param exception excepción lanzada al intentar escribir en Redis
     * @param cache instancia de caché afectada
     * @param key clave asociada al valor
     * @param value objeto que se intentó serializar y almacenar
     */
    @Override
    public void handleCachePutError(@NonNull RuntimeException exception, @NonNull Cache cache, @NonNull Object key, Object value) {
        // No propagar errores de escritura en caché; la respuesta calculada desde BD sigue siendo válida.
        log.warn("Error al escribir clave '{}' en la caché '{}': {}", key, cache.getName(), exception.getMessage());
    }

    /**
     * Maneja fallos al invalidar una entrada puntual durante operaciones {@code @CacheEvict}.
     *
     * @param exception excepción ocurrida durante la invalidación
     * @param cache instancia de caché afectada
     * @param key clave que se intentó desalojar
     */
    @Override
    public void handleCacheEvictError(@NonNull RuntimeException exception, @NonNull Cache cache, @NonNull Object key) {
        // Evitar que un fallo en invalidación de caché bloquee una mutación ya persistida en base de datos.
        log.warn("Error al invalidar clave '{}' de la caché '{}': {}", key, cache.getName(), exception.getMessage());
    }

    /**
     * Maneja fallos al vaciar completamente una región de caché ({@code allEntries = true}).
     *
     * @param exception excepción lanzada al ejecutar la limpieza global de la caché
     * @param cache instancia de caché afectada
     */
    @Override
    public void handleCacheClearError(@NonNull RuntimeException exception, @NonNull Cache cache) {
        // Registrar el incidente operativo sin interrumpir la transacción de negocio en curso.
        log.warn("Error al vaciar la caché '{}': {}", cache.getName(), exception.getMessage());
    }
}

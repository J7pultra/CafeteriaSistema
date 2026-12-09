package com.sistemacafe.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Aspecto AOP encargado de sincronizar el versionado distribuido del catálogo en Redis DB 0
 * mediante el incremento atómico de la clave compartida {@code coffee:catalog:version}.
 *
 * <p>Cada vez que el backend REST ejecuta exitosamente una mutación sobre productos o sobre
 * órdenes que alteran inventario disponible (creación, actualización, desactivación, procesamiento
 * o cancelación), este aspecto incrementa el contador de versión para que el servicio cliente MCP
 * y sus cachés multinivel invaliden instantáneamente snapshots obsoletos del catálogo.
 *
 * <p>La anotación {@link ConditionalOnBean} asegura que el aspecto solo se registre cuando existe
 * un {@link StringRedisTemplate} activo en el contexto (por ejemplo, puede omitirse en perfiles sin Redis).
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
@ConditionalOnBean(StringRedisTemplate.class)
public class CatalogVersionSyncAspect {

    /** Clave monótona compartida en Redis que representa la versión lógica vigente del catálogo. */
    public static final String CATALOG_VERSION_KEY = "coffee:catalog:version";

    private final StringRedisTemplate stringRedisTemplate;

    /**
     * Consejo {@code AfterReturning} disparado tras completarse sin errores las operaciones de
     * escritura sobre {@code ProductServiceImpl} y {@code OrderServiceImpl}.
     *
     * <p>Aplica degradación segura: si Redis no responde momentáneamente, registra un mensaje de
     * depuración y no aborta ni revierte la transacción principal en PostgreSQL.
     */
    @AfterReturning(
            "execution(* com.sistemacafe.service.impl.ProductServiceImpl.create*(..)) || "
                    + "execution(* com.sistemacafe.service.impl.ProductServiceImpl.update*(..)) || "
                    + "execution(* com.sistemacafe.service.impl.ProductServiceImpl.deactivate*(..)) || "
                    + "execution(* com.sistemacafe.service.impl.OrderServiceImpl.create*(..)) || "
                    + "execution(* com.sistemacafe.service.impl.OrderServiceImpl.process*(..)) || "
                    + "execution(* com.sistemacafe.service.impl.OrderServiceImpl.cancel*(..))"
    )
    public void bumpCatalogVersionOnMutation() {
        try {
            // Paso 1: Incrementar atómicamente en Redis el número de versión del catálogo para notificar a consumidores IA/MCP.
            stringRedisTemplate.opsForValue().increment(CATALOG_VERSION_KEY);
        } catch (Exception ex) {
            // Paso 2: Degradar de forma controlada ante fallos de red con Redis sin impactar la respuesta REST.
            log.debug("No se pudo incrementar {} en Redis (degradación segura): {}", CATALOG_VERSION_KEY, ex.getMessage());
        }
    }
}

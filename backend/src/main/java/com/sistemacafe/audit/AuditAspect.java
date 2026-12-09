package com.sistemacafe.audit;

import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Aspecto AOP encargado de interceptar métodos de servicio anotados con {@link Audited}
 * para capturar automáticamente el estado previo y posterior de las operaciones críticas
 * de negocio y persistir la trazabilidad en {@code audit_logs}.
 *
 * <p>Flujo arquitectónico:
 * <ul>
 *   <li>Antes de ejecutar el método objetivo, resuelve el identificador de entidad y captura
 *       un snapshot liviano si la acción modifica o elimina un registro existente.</li>
 *   <li>Ejecuta el método de negocio mediante {@link ProceedingJoinPoint}.</li>
 *   <li>Tras completarse exitosamente la operación, determina el estado resultante y delega
 *       el registro asíncrono o desacoplado en {@link AuditLogService}.</li>
 * </ul>
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class AuditAspect {

    private final AuditLogService auditLogService;
    private final AuditStateResolver stateResolver;

    /**
     * Consejo {@code Around} que envuelve la ejecución de cualquier método marcado con {@link Audited}.
     *
     * <p>Si el registro de auditoría falla por un error secundario, se registra una advertencia en
     * logs sin interrumpir ni revertir la operación de negocio ya completada.
     *
     * @param joinPoint punto de unión AOP que encapsula el método interceptado y sus argumentos
     * @param audited instancia de la anotación {@link Audited} con la acción y entidad configuradas
     * @return resultado original devuelto por el método de negocio interceptado
     * @throws Throwable si el método de negocio interceptado lanza una excepción
     */
    @Around("@annotation(audited)")
    public Object auditCriticalOperation(ProceedingJoinPoint joinPoint, Audited audited) throws Throwable {
        // Paso 1: Extraer el identificador objetivo desde los argumentos cuando la operación opera sobre un ID existente.
        Long targetId = stateResolver.extractEntityIdFromArgs(joinPoint.getArgs());

        // Paso 2: Capturar snapshot del estado previo únicamente en operaciones destructivas o mutadoras.
        Map<String, Object> previousState = shouldCapturePreviousState(audited.action())
                ? safeCaptureSnapshot(audited.entity(), targetId)
                : null;

        // Paso 3: Delegar la ejecución real del método de servicio bajo la transacción de negocio.
        Object result = joinPoint.proceed();

        try {
            // Paso 4: Determinar el ID definitivo de la entidad (prioriza el argumento; si es creación, lo obtiene del retorno).
            String entityId = targetId != null
                    ? String.valueOf(targetId)
                    : stateResolver.extractEntityIdFromResult(result);

            // Paso 5: Resolver la representación del nuevo estado y el código HTTP semántico asociado a la acción.
            Object newState = resolveNewState(audited.entity(), targetId, result);
            int httpStatus = audited.action() == AuditActionType.CREATE ? 201 : 200;

            // Paso 6: Construir el comando inmutable de auditoría y delegar su sanitización y persistencia.
            auditLogService.recordEvent(AuditEventCommand.builder()
                    .actionType(audited.action())
                    .entityName(audited.entity())
                    .entityId(entityId)
                    .previousState(previousState)
                    .newState(newState)
                    .httpStatus(httpStatus)
                    .details("Ejecución auditada de " + joinPoint.getSignature().getName())
                    .build());
        } catch (Exception ex) {
            // Paso 7: Aislar fallos del subsistema de auditoría para no afectar la disponibilidad de la operación principal.
            log.warn("No se pudo persistir auditoría para {}.{}: {}",
                    audited.entity(), joinPoint.getSignature().getName(), ex.getMessage());
        }

        return result;
    }

    /**
     * Evalúa si la acción auditada requiere snapshot del estado anterior a la mutación.
     *
     * @param action tipo de acción de negocio declarada en {@link Audited}
     * @return {@code true} para actualizaciones, eliminaciones, ajustes de stock o cambios de estado
     */
    private boolean shouldCapturePreviousState(AuditActionType action) {
        // Solo las operaciones sobre registros preexistentes disponen de estado previo comparable.
        return action == AuditActionType.UPDATE
                || action == AuditActionType.DELETE
                || action == AuditActionType.STOCK_ADJUST
                || action == AuditActionType.STATUS_CHANGE;
    }

    /**
     * Captura el snapshot previo de forma tolerante a fallos para evitar que un error de consulta
     * previa impida ejecutar el método de negocio.
     *
     * @param entity nombre lógico de la entidad auditada
     * @param id identificador primario de la entidad
     * @return mapa con los atributos clave de la entidad o {@code null} si no existe o ocurre un error
     */
    private Map<String, Object> safeCaptureSnapshot(String entity, Long id) {
        try {
            // Delegar la construcción del snapshot liviano al resolvedor especializado.
            return stateResolver.captureSnapshot(entity, id);
        } catch (Exception ex) {
            // Devolver null si el registro no existe aún o si ocurre un fallo transitorio de lectura.
            return null;
        }
    }

    /**
     * Resuelve el estado posterior de la entidad tras ejecutar el método interceptado.
     *
     * @param entity nombre lógico de la entidad auditada
     * @param targetId identificador de entidad extraído de los argumentos, si aplica
     * @param result valor devuelto por el método de servicio (normalmente un DTO de respuesta)
     * @return objeto de retorno cuando no es nulo, o un snapshot consultado tras la operación (ej. métodos void)
     */
    private Object resolveNewState(String entity, Long targetId, Object result) {
        // Paso 1: Si el método devolvió un DTO o resultado estructurado, usarlo directamente como estado nuevo.
        if (result != null) {
            return result;
        }
        // Paso 2: En métodos sin retorno (como delete/deactivate), consultar el estado persistido resultante.
        return safeCaptureSnapshot(entity, targetId);
    }
}

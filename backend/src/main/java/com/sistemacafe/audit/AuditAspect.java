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
 * Aspecto AOP encargado de interceptar métodos anotados con {@link Audited} y registrar cambios de estado.
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class AuditAspect {

    private final AuditLogService auditLogService;
    private final AuditStateResolver stateResolver;

    @Around("@annotation(audited)")
    public Object auditCriticalOperation(ProceedingJoinPoint joinPoint, Audited audited) throws Throwable {
        Long targetId = stateResolver.extractEntityIdFromArgs(joinPoint.getArgs());
        Map<String, Object> previousState = shouldCapturePreviousState(audited.action())
                ? safeCaptureSnapshot(audited.entity(), targetId)
                : null;

        Object result = joinPoint.proceed();

        try {
            String entityId = targetId != null
                    ? String.valueOf(targetId)
                    : stateResolver.extractEntityIdFromResult(result);

            Object newState = resolveNewState(audited.entity(), targetId, result);
            int httpStatus = audited.action() == AuditActionType.CREATE ? 201 : 200;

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
            log.warn("No se pudo persistir auditoría para {}.{}: {}",
                    audited.entity(), joinPoint.getSignature().getName(), ex.getMessage());
        }

        return result;
    }

    private boolean shouldCapturePreviousState(AuditActionType action) {
        return action == AuditActionType.UPDATE
                || action == AuditActionType.DELETE
                || action == AuditActionType.STOCK_ADJUST
                || action == AuditActionType.STATUS_CHANGE;
    }

    private Map<String, Object> safeCaptureSnapshot(String entity, Long id) {
        try {
            return stateResolver.captureSnapshot(entity, id);
        } catch (Exception ex) {
            return null;
        }
    }

    private Object resolveNewState(String entity, Long targetId, Object result) {
        if (result != null) {
            return result;
        }
        return safeCaptureSnapshot(entity, targetId);
    }
}

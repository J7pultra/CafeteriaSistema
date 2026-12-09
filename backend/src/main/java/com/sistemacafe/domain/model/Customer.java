// ============================================================================
// Rol arquitectónico: Entidad JPA de dominio que modela al cliente comercial
// (`customers`), desacoplada de la cuenta de autenticación (`users`) pero
// vinculada lógicamente por correo electrónico único e invariantes de lealtad.
// ============================================================================
package com.sistemacafe.domain.model;

import com.sistemacafe.domain.enums.CustomerTier;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * Entidad persistente que representa a un cliente registrado o generado vía checkout de invitado.
 * <p>
 * Mapea la tabla {@code customers} con restricción de unicidad {@code uk_customers_email} e
 * índices sobre {@code email}, {@code last_name}, {@code tier} y {@code active} para consultas
 * paginadas y segmentación en el dashboard. Hereda de {@link AuditableEntity} auditoría de
 * creación/edición y bloqueo optimista; utiliza baja lógica mediante {@code active = false}.
 * <p>
 * La identidad de igualdad/hash ({@link EqualsAndHashCode}) se basa exclusivamente en {@code email}
 * para evitar inconsistencias en colecciones antes de la asignación de {@code id}.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString
@EqualsAndHashCode(callSuper = false, onlyExplicitlyIncluded = true)
@Entity
@Table(
    name = "customers",
    indexes = {
        @Index(name = "idx_customers_email", columnList = "email"),
        @Index(name = "idx_customers_last_name", columnList = "last_name"),
        @Index(name = "idx_customers_tier", columnList = "tier"),
        @Index(name = "idx_customers_active", columnList = "active")
    },
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_customers_email", columnNames = "email")
    }
)
public class Customer extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "first_name", nullable = false, length = 60)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 60)
    private String lastName;

    /** Correo electrónico único usado también para enlazar pedidos con la sesión autenticada. */
    @EqualsAndHashCode.Include
    @Column(name = "email", nullable = false, length = 100)
    private String email;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "address", length = 250)
    private String address;

    @Builder.Default
    @Column(name = "loyalty_points", nullable = false)
    private Integer loyaltyPoints = 0;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "tier", nullable = false, length = 20)
    private CustomerTier tier = CustomerTier.BRONZE;

    /** Indicador de vigencia comercial; {@code false} representa baja lógica sin perder historial de órdenes. */
    @Builder.Default
    @Column(name = "active", nullable = false)
    private boolean active = true;

    /**
     * Construye el nombre completo concatenando nombre y apellido.
     *
     * @return nombre completo del cliente para vistas y respuestas DTO
     */
    public String getFullName() {
        return firstName + " " + lastName;
    }

    /**
     * Acredita puntos positivos al saldo del cliente y actualiza su nivel de lealtad.
     * <p>
     * Ignora valores menores o iguales a cero para proteger la invariante acumulativa.
     *
     * @param points cantidad de puntos ganados (típicamente parte entera del total de la orden)
     */
    public void addLoyaltyPoints(int points) {
        if (points > 0) {
            this.loyaltyPoints += points;
            recalculateTier();
        }
    }

    /**
     * Descuenta puntos de lealtad si el saldo disponible cubre el canje solicitado.
     *
     * @param points cantidad de puntos a redimir; debe ser positiva y menor o igual al saldo actual
     * @return {@code true} si el canje fue aplicado; {@code false} si la cantidad es inválida o insuficiente
     */
    public boolean redeemLoyaltyPoints(int points) {
        if (points > 0 && this.loyaltyPoints >= points) {
            this.loyaltyPoints -= points;
            return true;
        }
        return false;
    }

    /**
     * Recalcula el nivel {@link CustomerTier} según los umbrales de negocio vigentes:
     * {@code >= 1000} ({@code PLATINUM}), {@code >= 500} ({@code GOLD}),
     * {@code >= 200} ({@code SILVER}) y {@code < 200} ({@code BRONZE}).
     */
    public void recalculateTier() {
        if (this.loyaltyPoints >= 1000) {
            this.tier = CustomerTier.PLATINUM;
        } else if (this.loyaltyPoints >= 500) {
            this.tier = CustomerTier.GOLD;
        } else if (this.loyaltyPoints >= 200) {
            this.tier = CustomerTier.SILVER;
        } else {
            this.tier = CustomerTier.BRONZE;
        }
    }
}

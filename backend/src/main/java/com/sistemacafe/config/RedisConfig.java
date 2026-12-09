package com.sistemacafe.config;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.jsontype.impl.LaissezFaireSubTypeValidator;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Configuración central de caché distribuida con Redis y Spring Cache ({@link EnableCaching}).
 *
 * <p>Define:
 * <ul>
 *   <li>Un {@link CustomCacheErrorHandler} para degradar con seguridad a base de datos ante fallos de Redis.</li>
 *   <li>Un {@link ObjectMapper} tipado polimórfico con soporte ISO-8601 para almacenar DTOs y colecciones en JSON.</li>
 *   <li>Un {@link RedisTemplate} genérico con claves de texto plano y valores JSON legibles.</li>
 *   <li>Un {@link RedisCacheManager} con tiempos de expiración (TTL) diferenciados por dominio de caché.</li>
 * </ul>
 */
@Configuration
@EnableCaching
public class RedisConfig implements CachingConfigurer {

    /**
     * Registra el manejador global de errores de caché para que fallos de conexión o deserialización
     * en Redis no interrumpan las peticiones REST servidas con anotaciones {@code @Cacheable}/{@code @CacheEvict}.
     *
     * @return instancia de {@link CustomCacheErrorHandler} con política fail-open
     */
    @Override
    public CacheErrorHandler errorHandler() {
        // Delegar cualquier fallo de lectura/escritura/invalidación al handler resiliente.
        return new CustomCacheErrorHandler();
    }

    /**
     * Construye un {@link ObjectMapper} especializado para serialización en Redis con soporte
     * de fechas {@code java.time} y metadatos de tipo polimórfico ({@code @class}) necesarios para
     * reconstruir DTOs y respuestas paginadas al leer desde caché.
     *
     * @return instancia configurada de {@link ObjectMapper}
     */
    public ObjectMapper redisObjectMapper() {
        // Paso 1: Crear mapper aislado (no @Bean) para no alterar el ObjectMapper HTTP de Jackson en MVC.
        ObjectMapper objectMapper = new ObjectMapper();
        // Paso 2: Habilitar serialización ISO-8601 de LocalDateTime/LocalDate evitando arreglos numéricos.
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        // Paso 3: Ignorar propiedades desconocidas para tolerar evolución de esquema en DTOs cacheados.
        objectMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        // Paso 4: Incluir información de tipo en clases no finales para deserializar objetos genéricos desde Redis.
        objectMapper.activateDefaultTyping(
                LaissezFaireSubTypeValidator.instance,
                ObjectMapper.DefaultTyping.NON_FINAL,
                JsonTypeInfo.As.PROPERTY
        );
        return objectMapper;
    }

    /**
     * Configura el {@link RedisTemplate} empleado para operaciones directas clave/valor y hashes en Redis.
     *
     * @param connectionFactory fábrica de conexiones Redis administrada por Spring Boot
     * @return plantilla Redis configurada con claves en UTF-8 y valores JSON
     */
    @Bean
    @ConditionalOnProperty(name = "spring.cache.type", havingValue = "redis", matchIfMissing = true)
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        // Paso 1: Vincular la fábrica de conexiones Lettuce/Jedis al template.
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        // Paso 2: Configurar serializadores de cadena para claves y Jackson JSON para valores y hashes.
        GenericJackson2JsonRedisSerializer jsonSerializer = new GenericJackson2JsonRedisSerializer(redisObjectMapper());
        StringRedisSerializer stringSerializer = new StringRedisSerializer();

        template.setKeySerializer(stringSerializer);
        template.setValueSerializer(jsonSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setHashValueSerializer(jsonSerializer);

        // Paso 3: Inicializar internamente los serializadores antes de exponer el bean.
        template.afterPropertiesSet();
        return template;
    }

    /**
     * Configura el gestor de cachés {@link RedisCacheManager} utilizado por las anotaciones
     * declarativas {@code @Cacheable} y {@code @CacheEvict}, asignando TTLs ajustados a la volatilidad
     * de cada conjunto de datos.
     *
     * @param connectionFactory fábrica de conexiones Redis
     * @return administrador de cachés Redis con TTLs diferenciados y exclusión de valores nulos
     */
    @Bean
    @ConditionalOnProperty(name = "spring.cache.type", havingValue = "redis", matchIfMissing = true)
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        // Paso 1: Crear serializador JSON compartido con tipado polimórfico.
        GenericJackson2JsonRedisSerializer jsonSerializer = new GenericJackson2JsonRedisSerializer(redisObjectMapper());

        // Paso 2: Definir la política base (TTL de 10 minutos, sin cachear nulos para evitar datos fantasma).
        RedisCacheConfiguration defaultCacheConfig = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                .disableCachingNullValues()
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(jsonSerializer));

        // Paso 3: Asignar TTLs específicos por región según frecuencia de cambio y criticidad operativa.
        Map<String, RedisCacheConfiguration> cacheConfigurations = new HashMap<>();
        cacheConfigurations.put("product_detail", defaultCacheConfig.entryTtl(Duration.ofMinutes(30)));
        cacheConfigurations.put("products", defaultCacheConfig.entryTtl(Duration.ofMinutes(15)));
        cacheConfigurations.put("low_stock_products", defaultCacheConfig.entryTtl(Duration.ofMinutes(5)));
        cacheConfigurations.put("dashboard_metrics", defaultCacheConfig.entryTtl(Duration.ofMinutes(5)));
        cacheConfigurations.put("coffee_skills", defaultCacheConfig.entryTtl(Duration.ofMinutes(60)));

        // Paso 4: Construir e inyectar el RedisCacheManager con configuraciones iniciales y por defecto.
        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaultCacheConfig)
                .withInitialCacheConfigurations(cacheConfigurations)
                .build();
    }
}

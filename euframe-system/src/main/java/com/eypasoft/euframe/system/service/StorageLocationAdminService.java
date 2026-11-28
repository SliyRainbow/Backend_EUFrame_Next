package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.SharedCookieDomain;
import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.ConfigurationField;
import com.eypasoft.euframe.objectstorage.StorageAdapterRegistry;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import com.eypasoft.euframe.objectstorage.StorageLocationUsage;
import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import com.eypasoft.euframe.system.repository.StorageLocationRepository;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Admin use cases for storage locations: the adapter and delivery-mode schemas the console renders, the list,
 * saving with the location's secrets sealed, and the connection test.
 *
 * <p>A location's settings are its adapter's fields plus those of its delivery mode. Values of another delivery
 * mode's fields are dropped when the mode changes; anything neither declares is refused.</p>
 */
@Service
@DependsOn("storageCredentialRotation")
public class StorageLocationAdminService {

    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9-]{1,62}$");
    private static final Set<String> DELIVERY_FIELD_KEYS = Arrays.stream(DeliveryMode.values())
            .flatMap(mode -> mode.fields().stream())
            .map(ConfigurationField::key)
            .collect(Collectors.toUnmodifiableSet());

    private final StorageLocationRepository repository;
    private final ConfigurationSecretCipher cipher;
    private final StorageAdapterRegistry adapters;
    private final StorageLocationCatalog catalog;
    private final List<StorageLocationUsage> usageQueries;
    private final RuntimeSettingsProvider settings;

    public StorageLocationAdminService(StorageLocationRepository repository, ConfigurationSecretCipher cipher,
                                       StorageAdapterRegistry adapters, StorageLocationCatalog catalog,
                                       List<StorageLocationUsage> usageQueries, RuntimeSettingsProvider settings) {
        this.repository = repository;
        this.cipher = cipher;
        this.adapters = adapters;
        this.catalog = catalog;
        this.usageQueries = List.copyOf(usageQueries);
        this.settings = settings;
    }

    public List<AdapterView> adapters() {
        return adapters.descriptors().stream().map(AdapterView::of).toList();
    }

    public List<DeliveryModeView> deliveryModes() {
        return Arrays.stream(DeliveryMode.values()).map(DeliveryModeView::of).toList();
    }

    @Transactional(readOnly = true)
    public List<LocationView> listViews() {
        return repository.findAllByOrderByDisplayNameAsc().stream().map(this::view).toList();
    }

    @Transactional
    public LocationView save(SaveLocation command) {
        validate(command);
        String code = normalize(command.locationCode());
        StorageAdapterDescriptor adapter = requireAdapter(command.providerKind()).descriptor();
        String kind = normalize(adapter.providerKind());
        DeliveryMode delivery = DeliveryMode.fromCode(command.deliveryMode())
                .filter(adapter.deliveryModes()::contains)
                .orElseThrow(() -> new BusinessException("该适配器不支持所选交付方式"));
        if (command.defaultUpload() && adapter.readOnly()) throw new BusinessException("只读的存储位置不能作为默认上传位置");
        if (command.defaultUpload() && adapter.serverUploadTransit()) {
            throw new BusinessException(400, "storage.direct_upload_required", "该适配器上传需要服务器转传，不能作为默认上传位置");
        }
        repository.lockConfiguration();
        StorageLocationEntity entity = repository.findByLocationCode(code).orElseGet(StorageLocationEntity::new);
        boolean existing = entity.getId() != null;
        if (existing && !entity.getProviderKind().equals(kind)) {
            throw new BusinessException("已使用的位置不能修改适配器类型，请新建位置");
        }
        if (existing && entity.isDefaultUpload() && !command.defaultUpload()) {
            throw new BusinessException("不能直接取消当前默认上传位置，请先将另一个已启用位置设为默认");
        }

        List<ConfigurationField> fields = fieldsOf(adapter, delivery);
        Map<String, String> settingValues = withDefaults(fields, accepted(command.settings(), fields));
        Map<String, String> secrets = new LinkedHashMap<>();
        if (existing) secrets.putAll(onlyFields(cipher.decrypt(code, entity.getEncryptedSecrets()), fields));
        accepted(command.secrets(), fields).forEach((key, value) -> {
            if (!value.isBlank()) secrets.put(key, value);
        });
        if (existing && (entity.getBindingLockedAt() != null || isReferenced(code))) {
            protectBindingFields(adapter, entity, settingValues, secrets, code);
        }
        requireValues(fields, settingValues, secrets);
        requireDeliveryAddress(delivery, command.deliveryBaseUrl());

        if (command.defaultUpload()) repository.clearDefaultUpload();
        entity.setLocationCode(code);
        entity.setDisplayName(command.displayName().trim());
        entity.setProviderKind(kind);
        entity.setEnabled(command.enabled());
        entity.setDefaultUpload(command.defaultUpload());
        entity.setDeliveryMode(delivery);
        entity.setDeliveryBaseUrl(trim(command.deliveryBaseUrl()));
        entity.setSettings(new LinkedHashMap<>(settingValues));
        entity.setEncryptedSecrets(cipher.encrypt(code, secrets));
        entity.setUpdatedAt(Instant.now());
        return view(repository.save(entity));
    }

    /** Tests the saved configuration, so a passing test always describes what the site will use. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void testConnection(String code) {
        StorageLocationDefinition location = catalog.findAny(code)
                .orElseThrow(() -> new IllegalArgumentException("存储位置不存在"));
        ObjectStorageProvider provider = requireAdapter(location.providerKind()).create(location);
        try {
            provider.validateConnection();
        } finally {
            closeQuietly(provider);
        }
    }

    private LocationView view(StorageLocationEntity entity) {
        Set<String> configuredSecretKeys = cipher.decrypt(entity.getLocationCode(), entity.getEncryptedSecrets())
                .entrySet().stream()
                .filter(secret -> secret.getValue() != null && !secret.getValue().isBlank())
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
        return new LocationView(entity.getLocationCode(), entity.getDisplayName(), entity.getProviderKind(),
                entity.isEnabled(), entity.isDefaultUpload(), entity.getDeliveryMode().code(),
                entity.getDeliveryBaseUrl(), entity.settingValues(), configuredSecretKeys,
                entity.getBindingLockedAt() != null || isReferenced(entity.getLocationCode()), entity.getUpdatedAt());
    }

    /**
     * A gateway location needs its own origin so browsers read files directly.
     * A gateway on a host of its own receives the media session cookie only when it shares a parent domain with the
     * site address in the site settings (site eqmemory.cn, gateway file.eqmemory.cn).
     */
    private void requireDeliveryAddress(DeliveryMode delivery, String deliveryBaseUrl) {
        if (delivery != DeliveryMode.WORKER_GATEWAY) return;
        String address = trim(deliveryBaseUrl);
        Optional<String> gatewayHost = SharedCookieDomain.hostOf(address);
        if (gatewayHost.isEmpty()) {
            throw new BusinessException("网关地址要填网关域名的完整地址（如 https://files.example.com）");
        }
        boolean sameSite = SharedCookieDomain.hostOf(settings.siteUrl())
                .flatMap(siteHost -> SharedCookieDomain.of(siteHost, gatewayHost.get()))
                .isPresent();
        if (!sameSite) {
            throw new BusinessException("网关地址要和站点设置里的站点地址同属一个上级域名（例如站点 example.com、"
                    + "网关 files.example.com），浏览器才会把会话 cookie 带给网关；开发站也请使用同站点的 HTTPS 域名");
        }
    }

    private static void validate(SaveLocation command) {
        if (command == null || !CODE.matcher(normalize(command.locationCode())).matches()) {
            throw new BusinessException("位置代码格式无效");
        }
        if (command.displayName() == null || command.displayName().isBlank() || command.displayName().length() > 128) {
            throw new BusinessException("位置名称无效");
        }
        if (command.defaultUpload() && !command.enabled()) throw new BusinessException("默认上传位置必须启用");
    }

    private static List<ConfigurationField> fieldsOf(StorageAdapterDescriptor adapter, DeliveryMode delivery) {
        List<ConfigurationField> fields = new ArrayList<>(adapter.fields());
        fields.addAll(delivery.fields());
        return List.copyOf(fields);
    }

    /**
     * The submitted values of this location's fields. Another delivery mode's values are dropped (the form still
     * holds them right after the mode changes); keys nobody declares are refused.
     */
    private static Map<String, String> accepted(Map<String, String> submitted, List<ConfigurationField> fields) {
        Set<String> known = keys(fields);
        Map<String, String> accepted = new LinkedHashMap<>();
        if (submitted == null) return accepted;
        submitted.forEach((rawKey, rawValue) -> {
            if (rawKey == null || rawKey.isBlank()) return;
            String key = rawKey.trim();
            if (known.contains(key)) {
                accepted.put(key, trim(rawValue));
            } else if (!DELIVERY_FIELD_KEYS.contains(key)) {
                throw new BusinessException("配置包含适配器和交付方式都不认识的字段");
            }
        });
        return accepted;
    }

    private static Map<String, String> onlyFields(Map<String, String> values, List<ConfigurationField> fields) {
        Set<String> known = keys(fields);
        Map<String, String> kept = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (known.contains(key)) kept.put(key, value);
        });
        return kept;
    }

    private static Map<String, String> withDefaults(List<ConfigurationField> fields, Map<String, String> values) {
        Map<String, String> result = new LinkedHashMap<>(values);
        for (ConfigurationField field : fields) {
            if (field.secret() || isBlank(field.defaultValue())) continue;
            if (isBlank(result.get(field.key()))) result.put(field.key(), field.defaultValue());
        }
        return result;
    }

    private static void requireValues(List<ConfigurationField> fields, Map<String, String> settingValues,
                                      Map<String, String> secrets) {
        for (ConfigurationField field : fields) {
            String value = field.secret() ? secrets.get(field.key()) : settingValues.get(field.key());
            if (isBlank(value)) {
                if (field.required() && isBlank(field.defaultValue())) throw new BusinessException(field.label() + "不能为空");
                continue;
            }
            if (!field.secret() && !wellFormed(field, value)) throw new BusinessException(field.label() + "格式无效");
        }
    }

    private static boolean wellFormed(ConfigurationField field, String value) {
        try {
            return switch (field.type()) {
                case URL -> {
                    URI uri = URI.create(value);
                    yield ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                            && uri.getHost() != null;
                }
                case NUMBER -> {
                    new BigDecimal(value);
                    yield true;
                }
                case BOOLEAN -> "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value);
                default -> true;
            };
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    /** Where a referenced location's objects live (endpoint, bucket, root directory) cannot move under them. */
    private void protectBindingFields(StorageAdapterDescriptor adapter, StorageLocationEntity entity,
                                      Map<String, String> nextSettings, Map<String, String> nextSecrets, String code) {
        Map<String, String> oldSettings = withDefaults(adapter.fields(), entity.settingValues());
        Map<String, String> oldSecrets = cipher.decrypt(code, entity.getEncryptedSecrets());
        for (ConfigurationField field : adapter.fields()) {
            if (!field.locationBinding()) continue;
            String oldValue = field.secret() ? oldSecrets.get(field.key()) : oldSettings.get(field.key());
            String nextValue = field.secret() ? nextSecrets.get(field.key()) : nextSettings.get(field.key());
            // Imported gateway configurations may not have had an S3 endpoint yet.
            // Filling a missing value is safe; replacing an established destination is not.
            if (!isBlank(oldValue) && !Objects.equals(trim(oldValue), trim(nextValue))) {
                throw new BusinessException(field.label() + "在位置被资产或上传会话引用后不能修改，请新建存储位置");
            }
        }
    }

    private ObjectStorageProviderFactory requireAdapter(String providerKind) {
        return adapters.find(providerKind)
                .orElseThrow(() -> new BusinessException("未安装存储适配器：" + providerKind));
    }

    private boolean isReferenced(String code) {
        return usageQueries.stream().anyMatch(query -> query.isReferenced(code));
    }

    private static void closeQuietly(ObjectStorageProvider provider) {
        if (!(provider instanceof AutoCloseable closeable)) return;
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 连接测试用完即弃，关闭失败不影响测试结论
        }
    }

    private static Set<String> keys(List<ConfigurationField> fields) {
        return fields.stream().map(ConfigurationField::key).collect(Collectors.toUnmodifiableSet());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String normalize(String value) {
        return trim(value).toLowerCase(Locale.ROOT);
    }

    /** An installed adapter as the admin console renders it; delivery modes by code. */
    public record AdapterView(String providerKind, String displayName, String description,
                              List<ConfigurationField> fields, List<String> deliveryModes, boolean readOnly, boolean serverUploadTransit) {
        static AdapterView of(StorageAdapterDescriptor descriptor) {
            return new AdapterView(descriptor.providerKind(), descriptor.displayName(), descriptor.description(),
                    descriptor.fields(), descriptor.deliveryModes().stream().map(DeliveryMode::code).toList(),
                    descriptor.readOnly(), descriptor.serverUploadTransit());
        }
    }

    /** A delivery mode and the settings it needs on a location, as the admin console renders them. */
    public record DeliveryModeView(String code, List<ConfigurationField> fields) {
        static DeliveryModeView of(DeliveryMode mode) {
            return new DeliveryModeView(mode.code(), mode.fields());
        }
    }

    public record LocationView(String locationCode, String displayName, String providerKind, boolean enabled,
                               boolean defaultUpload, String deliveryMode, String deliveryBaseUrl,
                               Map<String, String> settings, Set<String> configuredSecretKeys, boolean referenced,
                               Instant updatedAt) {
    }

    public record SaveLocation(String locationCode, String displayName, String providerKind, boolean enabled,
                               boolean defaultUpload, String deliveryMode, String deliveryBaseUrl,
                               Map<String, String> settings, Map<String, String> secrets) {
    }
}

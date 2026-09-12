package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.objectstorage.*;
import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import com.eypasoft.euframe.system.repository.StorageLocationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/** Admin use cases and runtime read catalog for plugin-backed storage locations. */
@Service
public class StorageLocationService implements StorageLocationCatalog {
    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9-]{1,62}$");
    private final StorageLocationRepository repository;
    private final ConfigurationSecretCipher cipher;
    private final Map<String, ObjectStorageProviderFactory> factories;
    private final List<StorageLocationUsage> usageQueries;

    public StorageLocationService(StorageLocationRepository repository, ConfigurationSecretCipher cipher,
                                  List<ObjectStorageProviderFactory> factories, List<StorageLocationUsage> usageQueries) {
        this.repository = repository;
        this.cipher = cipher;
        Map<String, ObjectStorageProviderFactory> indexed = new TreeMap<>();
        for (ObjectStorageProviderFactory factory : factories) {
            String kind = normalize(factory.descriptor().providerKind());
            if (indexed.put(kind, factory) != null) throw new IllegalStateException("重复的存储适配器：" + kind);
        }
        this.factories = Map.copyOf(indexed);
        this.usageQueries = List.copyOf(usageQueries);
    }

    public List<StorageAdapterDescriptor> adapters() {
        return factories.values().stream().map(ObjectStorageProviderFactory::descriptor)
                .sorted(Comparator.comparing(StorageAdapterDescriptor::providerKind)).toList();
    }

    @Transactional(readOnly = true)
    public List<LocationView> listViews() {
        return repository.findAllByOrderByDisplayNameAsc().stream().map(this::view).toList();
    }

    @Transactional
    public LocationView save(SaveLocation command) {
        validate(command);
        String code = normalize(command.locationCode());
        String kind = normalize(command.providerKind());
        ObjectStorageProviderFactory factory = requireFactory(kind);
        StorageLocationEntity entity = repository.findByLocationCode(code).orElseGet(StorageLocationEntity::new);
        if (entity.getId() != null && !entity.getProviderKind().equals(kind)) {
            throw new IllegalArgumentException("已使用的位置不能修改适配器类型，请新建位置");
        }
        if (entity.getId() != null && entity.isDefaultUpload() && !command.defaultUpload()) {
            throw new IllegalArgumentException("不能直接取消当前默认上传位置，请先将另一个已启用位置设为默认");
        }
        Map<String, String> settings = withDefaults(factory.descriptor(), clean(command.settings()));
        Map<String, String> submittedSecrets = clean(command.secrets());
        Map<String, String> secrets = entity.getId() == null ? new LinkedHashMap<>()
                : new LinkedHashMap<>(cipher.decrypt(code, entity.getEncryptedSecrets()));
        submittedSecrets.forEach((key, value) -> { if (!value.isBlank()) secrets.put(key, value); });
        boolean referenced = entity.getId() != null && isReferenced(code);
        if (referenced) protectBindingFields(factory.descriptor(), entity, settings, secrets, code);
        validateAgainstDescriptor(factory.descriptor(), settings, secrets, command.deliveryMode());

        if (command.defaultUpload()) repository.clearDefaultUpload();
        entity.setLocationCode(code);
        entity.setDisplayName(command.displayName().trim());
        entity.setProviderKind(kind);
        entity.setEnabled(command.enabled());
        entity.setDefaultUpload(command.defaultUpload());
        entity.setDeliveryMode(normalize(command.deliveryMode()));
        entity.setDeliveryBaseUrl(trim(command.deliveryBaseUrl()));
        entity.setSettings(new LinkedHashMap<>(settings));
        entity.setEncryptedSecrets(cipher.encrypt(code, secrets));
        entity.setUpdatedAt(Instant.now());
        return view(repository.save(entity));
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void testConnection(String code, SaveLocation draft) {
        StorageLocationDefinition definition;
        if (draft == null) {
            definition = repository.findByLocationCode(normalize(code)).map(this::definition)
                    .orElseThrow(() -> new IllegalArgumentException("存储位置不存在"));
        } else {
            // Save first, then test persisted encrypted configuration. This avoids accepting credentials that
            // disappear after a successful test and makes the action fully auditable.
            throw new IllegalArgumentException("请先保存配置，再执行连接测试");
        }
        ObjectStorageProvider provider = requireFactory(definition.providerKind()).create(definition);
        try { provider.validateConnection(); } finally { if (provider instanceof AutoCloseable closeable) try { closeable.close(); } catch (Exception ignored) { } }
    }

    @Override @Transactional(readOnly = true)
    public Optional<StorageLocationDefinition> find(String code) {
        return repository.findByLocationCode(normalize(code)).filter(StorageLocationEntity::isEnabled).map(this::definition);
    }
    @Override @Transactional(readOnly = true)
    public Optional<StorageLocationDefinition> findAny(String code) {
        return repository.findByLocationCode(normalize(code)).map(this::definition);
    }
    @Override @Transactional(readOnly = true)
    public Optional<StorageLocationDefinition> defaultUploadLocation() {
        return repository.findFirstByEnabledTrueAndDefaultUploadTrue().map(this::definition);
    }
    @Override @Transactional(readOnly = true)
    public List<StorageLocationDefinition> allEnabled() {
        return repository.findAllByEnabledTrueOrderByDisplayNameAsc().stream().map(this::definition).toList();
    }

    private StorageLocationDefinition definition(StorageLocationEntity entity) {
        return new StorageLocationDefinition(entity.getLocationCode(), entity.getDisplayName(), entity.getProviderKind(),
                entity.isEnabled(), entity.isDefaultUpload(), entity.getDeliveryMode(), entity.getDeliveryBaseUrl(),
                strings(entity.getSettings()), cipher.decrypt(entity.getLocationCode(), entity.getEncryptedSecrets()), entity.getUpdatedAt());
    }
    private LocationView view(StorageLocationEntity entity) {
        Set<String> configured = cipher.decrypt(entity.getLocationCode(), entity.getEncryptedSecrets()).entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isBlank()).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new LocationView(entity.getLocationCode(), entity.getDisplayName(), entity.getProviderKind(), entity.isEnabled(),
                entity.isDefaultUpload(), entity.getDeliveryMode(), entity.getDeliveryBaseUrl(), strings(entity.getSettings()),
                configured, isReferenced(entity.getLocationCode()), entity.getUpdatedAt());
    }

    private void validate(SaveLocation c) {
        if (c == null || !CODE.matcher(normalize(c.locationCode())).matches()) throw new IllegalArgumentException("位置代码格式无效");
        if (c.displayName() == null || c.displayName().isBlank() || c.displayName().length() > 128) throw new IllegalArgumentException("位置名称无效");
        if (c.defaultUpload() && !c.enabled()) throw new IllegalArgumentException("默认上传位置必须启用");
    }
    private static void validateAgainstDescriptor(StorageAdapterDescriptor d, Map<String,String> settings, Map<String,String> secrets, String delivery) {
        Set<String> allowed = d.fields().stream().map(StorageAdapterDescriptor.ConfigurationField::key).collect(java.util.stream.Collectors.toSet());
        if (!allowed.containsAll(settings.keySet()) || !allowed.containsAll(secrets.keySet())) throw new IllegalArgumentException("配置包含适配器不认识的字段");
        for (var field : d.fields()) if (field.required()) {
            String value = field.secret() ? secrets.get(field.key()) : settings.get(field.key());
            if ((value == null || value.isBlank()) && (field.defaultValue() == null || field.defaultValue().isBlank()))
                throw new IllegalArgumentException(field.label() + "不能为空");
        }
        if (!d.deliveryModes().contains(normalize(delivery))) throw new IllegalArgumentException("该适配器不支持所选交付方式");
        for (var field : d.fields()) {
            String value = field.secret() ? secrets.get(field.key()) : settings.get(field.key());
            if (value == null || value.isBlank() || field.secret()) continue;
            try {
                switch (field.type()) {
                    case URL -> {
                        java.net.URI uri = java.net.URI.create(value);
                        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                                || uri.getHost() == null) throw new IllegalArgumentException();
                    }
                    case NUMBER -> new java.math.BigDecimal(value);
                    case BOOLEAN -> {
                        if (!("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)))
                            throw new IllegalArgumentException();
                    }
                    default -> { }
                }
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException(field.label() + "格式无效");
            }
        }
    }
    private ObjectStorageProviderFactory requireFactory(String kind) {
        ObjectStorageProviderFactory factory = factories.get(normalize(kind));
        if (factory == null) throw new IllegalArgumentException("未安装存储适配器：" + kind);
        return factory;
    }
    private boolean isReferenced(String code) { return usageQueries.stream().anyMatch(query -> query.isReferenced(code)); }
    private void protectBindingFields(StorageAdapterDescriptor descriptor, StorageLocationEntity entity,
                                      Map<String,String> nextSettings, Map<String,String> nextSecrets, String code) {
        Map<String,String> oldSettings = withDefaults(descriptor, strings(entity.getSettings()));
        Map<String,String> oldSecrets = cipher.decrypt(code, entity.getEncryptedSecrets());
        for (var field : descriptor.fields()) {
            if (!field.locationBinding()) continue;
            String oldValue = field.secret() ? oldSecrets.get(field.key()) : oldSettings.get(field.key());
            String nextValue = field.secret() ? nextSecrets.get(field.key()) : nextSettings.get(field.key());
            if (!Objects.equals(trim(oldValue), trim(nextValue)))
                throw new IllegalArgumentException(field.label() + "在位置被资产或上传会话引用后不能修改，请新建存储位置");
        }
    }
    private static Map<String,String> strings(Map<String,?> source) { Map<String,String> out=new LinkedHashMap<>(); if(source!=null) source.forEach((k,v)->out.put(k,v==null?"":String.valueOf(v))); return Map.copyOf(out); }
    private static Map<String,String> clean(Map<String,String> source) { Map<String,String> out=new LinkedHashMap<>(); if(source!=null) source.forEach((k,v)->{if(k!=null&&!k.isBlank())out.put(k.trim(),trim(v));}); return out; }
    private static Map<String,String> withDefaults(StorageAdapterDescriptor descriptor, Map<String,String> settings) {
        Map<String,String> result = new LinkedHashMap<>(settings);
        descriptor.fields().stream().filter(field -> !field.secret()).forEach(field -> {
            if ((result.get(field.key()) == null || result.get(field.key()).isBlank())
                    && field.defaultValue() != null && !field.defaultValue().isBlank()) {
                result.put(field.key(), field.defaultValue());
            }
        });
        return result;
    }
    private static String trim(String v) { return v == null ? "" : v.trim(); }
    private static String normalize(String v) { return trim(v).toLowerCase(Locale.ROOT); }

    public record LocationView(String locationCode, String displayName, String providerKind, boolean enabled,
            boolean defaultUpload, String deliveryMode, String deliveryBaseUrl, Map<String,String> settings,
            Set<String> configuredSecretKeys, boolean referenced, Instant updatedAt) { }
    public record SaveLocation(String locationCode, String displayName, String providerKind, boolean enabled,
            boolean defaultUpload, String deliveryMode, String deliveryBaseUrl, Map<String,String> settings,
            Map<String,String> secrets) { }
}

package com.sparkora.deep.service;

import java.util.Map;
import java.util.Set;

/**
 * 10-27-ai-flavor-writing P1a(R11/design D9.2):单次深度写作的生成选项。
 *
 * <ul>
 *   <li>{@code materialMode}:素材密度 {@code compact}(默认,每节 ≤6 条)/ {@code standard}(≤10)/
 *       {@code legacy}(回滚到旧投影,UI 不暴露);</li>
 *   <li>{@code fewShot}:是否注入语感样本(默认 true);全局开关关闭时仍不注入;</li>
 *   <li>{@code fewShotSet}:{@code auto}(按风格哈希轮换,A/B 各一半)/ {@code A} / {@code B}。</li>
 * </ul>
 *
 * <p>非法值在构造时抛 {@link IllegalArgumentException},控制器映射 400。
 * 旧客户端不带 {@code writeOptions} 时使用 {@link #DEFAULT}(compact + fewShot + auto)。
 */
public record WriteOptions(String materialMode, boolean fewShot, String fewShotSet) {

    public static final String MODE_COMPACT = "compact";
    public static final String MODE_STANDARD = "standard";
    public static final String MODE_LEGACY = "legacy";

    public static final String SET_AUTO = "auto";
    public static final String SET_A = "A";
    public static final String SET_B = "B";

    private static final Set<String> MODES = Set.of(MODE_COMPACT, MODE_STANDARD, MODE_LEGACY);
    private static final Set<String> SETS = Set.of(SET_AUTO, SET_A, SET_B);

    /** 默认选项:compact + fewShot + auto(旧客户端缺省行为)。 */
    public static final WriteOptions DEFAULT = new WriteOptions(MODE_COMPACT, true, SET_AUTO);

    public WriteOptions {
        materialMode = normalizeMode(materialMode);
        fewShotSet = normalizeSet(fewShotSet);
    }

    /** 解析请求体里的 {@code writeOptions};null/缺失 → {@link #DEFAULT},类型/值非法 → 400 语义。 */
    public static WriteOptions fromMap(Object raw) {
        if (raw == null) return DEFAULT;
        if (!(raw instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException("writeOptions 必须是对象");
        }
        Object mode = m.get("materialMode");
        Object fewShot = m.get("fewShot");
        Object set = m.get("fewShotSet");
        return new WriteOptions(
                mode == null ? null : String.valueOf(mode),
                parseBoolean(fewShot),
                set == null ? null : String.valueOf(set));
    }

    private static String normalizeMode(String raw) {
        if (raw == null || raw.isBlank()) return MODE_COMPACT;
        String v = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (!MODES.contains(v)) {
            throw new IllegalArgumentException("非法素材密度: " + raw + "，仅支持 compact/standard/legacy");
        }
        return v;
    }

    private static String normalizeSet(String raw) {
        if (raw == null || raw.isBlank()) return SET_AUTO;
        String v = raw.trim();
        if (SET_AUTO.equalsIgnoreCase(v)) return SET_AUTO;
        if (SET_A.equalsIgnoreCase(v)) return SET_A;
        if (SET_B.equalsIgnoreCase(v)) return SET_B;
        throw new IllegalArgumentException("非法语感样本: " + raw + "，仅支持 auto/A/B");
    }

    private static boolean parseBoolean(Object raw) {
        if (raw == null) return true;
        if (raw instanceof Boolean b) return b;
        String v = String.valueOf(raw).trim();
        if ("true".equalsIgnoreCase(v)) return true;
        if ("false".equalsIgnoreCase(v)) return false;
        throw new IllegalArgumentException("非法 fewShot: " + raw + "，仅支持 true/false");
    }
}

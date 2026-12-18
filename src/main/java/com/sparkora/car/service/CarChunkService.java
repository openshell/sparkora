package com.sparkora.car.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.ai.EmbeddingBatchRunner;
import com.sparkora.car.client.EmbeddingClient;
import com.sparkora.domain.entity.CarChunkEntity;
import com.sparkora.domain.entity.CarModelEntity;
import com.sparkora.domain.entity.CarParamCleanEntity;
import com.sparkora.mapper.CarChunkMapper;
import com.sparkora.mapper.CarModelMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 车型块切分 + 向量化服务。
 *
 * <p>11-30 P2 起（11-30-car-vectors-p2）：**只保留叙述性块 RIGHTS（购车权益）**；
 * 参数/价格/车型信息不再进向量库（PARAM_GROUP / MODEL_INFO 已停写并清理存量），
 * 配置与性价比类事实改由结构化事实层（{@code CarFactService}）提供。
 * 参数切块「只取第一个版本」的历史限制随之消失。
 *
 * <p>流程:先清旧块+向量,再按权益生成 chunk_text,逐个调 embedding 入库。
 * 网络 embedding 无事务;本地入库短事务(09-27 统一为 REQUIRES_NEW 自注入范式,见 rebuildForModel)。
 */
@Slf4j
@Service
public class CarChunkService {

    private final CarModelMapper modelMapper;
    private final CarChunkMapper chunkMapper;
    private final EmbeddingClient embeddingClient;
    private final EmbeddingBatchRunner batchRunner;
    private final ObjectMapper json;
    /** 自注入代理（@Lazy）：让 {@link #replaceChunks} 的 REQUIRES_NEW 事务真的生效（this 调用不走代理）。 */
    @Autowired
    @Lazy
    private CarChunkService self;
    /** 单表 store（10-03 E1）；字段注入可选，单测直接 new 时为 null（同步守卫降级）。 */
    @Autowired(required = false)
    private com.sparkora.ai.vector.VectorStoreService vectorStoreService;

    public CarChunkService(CarModelMapper modelMapper, CarChunkMapper chunkMapper,
                           EmbeddingClient embeddingClient, EmbeddingBatchRunner batchRunner,
                           ObjectMapper json) {
        this.modelMapper = modelMapper;
        this.chunkMapper = chunkMapper;
        this.embeddingClient = embeddingClient;
        this.batchRunner = batchRunner;
        this.json = json;
    }

    /**
     * 重建某车型的全部文档块 + 向量(10-21 安全两阶段:先全部 embedding,再原子替换)。
     *
     * <p>11-30 P2：只保留叙述性块（RIGHTS 购车权益）；参数/车型信息块停写，
     * 存量由迁移 V36 清理。无权益的车型会清空该车型旧块/向量并返回 0。
     *
     * <p>旧实现「先删旧块/向量再 embedding」:embedding 失败会留下空库,静默丢块。现改为:
     * <ol>
     *   <li>按当前权益构建新块列表(纯计算,无写库);</li>
     *   <li>全部 embedding 在事务外完成(并发 + 单块重试 1 次);</li>
     *   <li>任一块失败 → **不替换**旧块/向量,返回 failed 计数(调用方记 PARTIAL);</li>
     *   <li>全部成功 → {@link #replaceChunks} 在一个事务内删旧+插新。</li>
     * </ol>
     * 返回统计供 syncOne/rebuildAll 判定终态,不再静默成功。
     */
    public com.sparkora.ai.EmbedStats rebuildForModel(Long modelId) {
        CarModelEntity m = modelMapper.selectById(modelId);
        if (m == null) return new com.sparkora.ai.EmbedStats(0, 0, 0);

        List<CarChunkEntity> chunks = new ArrayList<>(buildRightsChunks(m));
        for (CarChunkEntity d : chunks) d.setModelName(m.getName());
        if (chunks.isEmpty()) {
            (self == null ? this : self).replaceChunks(modelId, List.of(), List.of());
            return new com.sparkora.ai.EmbedStats(0, 0, 0);
        }

        // 阶段 1:全部 embedding(网络调用在事务外);persistFn 只把向量放入内存,不写库
        List<String> vectors = new ArrayList<>(java.util.Collections.nCopies(chunks.size(), (String) null));
        java.util.Map<CarChunkEntity, Integer> idx = new java.util.IdentityHashMap<>();
        for (int i = 0; i < chunks.size(); i++) idx.put(chunks.get(i), i);
        batchRunner.run(chunks, CarChunkEntity::getChunkText,
                (chunk, vec) -> {
                    Integer i = idx.get(chunk);
                    if (i == null) throw new IllegalStateException("块索引缺失");
                    vectors.set(i, vec);
                },
                "model=" + modelId, 4, 1);
        int failed = 0;
        for (String v : vectors) if (v == null) failed++;
        if (failed > 0) {
            log.warn("车型向量重建未替换(失败 {}/{},旧块/向量保留) model={}", failed, chunks.size(), modelId);
            return new com.sparkora.ai.EmbedStats(chunks.size(), chunks.size() - failed, failed);
        }

        // 阶段 2:事务内原子替换(全新块行 + 向量)
        (self == null ? this : self).replaceChunks(modelId, chunks, vectors);
        return new com.sparkora.ai.EmbedStats(chunks.size(), chunks.size(), 0);
    }

    /**
     * 原子替换车型块 + 向量:先清旧块与 store 向量,再插入新块(同一事务,失败回滚保留旧数据)。
     * 由 {@link #rebuildForModel} 经自注入代理调用,确保事务生效。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void replaceChunks(Long modelId, List<CarChunkEntity> chunks, List<String> vectors) {
        deleteByModelInternal(modelId);
        if (chunks == null) return;
        for (int i = 0; i < chunks.size(); i++) {
            CarChunkEntity chunk = chunks.get(i);
            chunk.setId(null);   // 新块行
            persistCarChunkInline(chunk, vectors.get(i));
        }
    }

    /** 删除块 + 对应 store 向量(不新开事务;供事务内替换与 deleteByModel 复用)。 */
    private void deleteByModelInternal(Long modelId) {
        List<CarChunkEntity> chunks = chunkMapper.selectList(new QueryWrapper<CarChunkEntity>().eq("model_id", modelId));
        List<Long> chunkIds = new ArrayList<>();
        for (CarChunkEntity d : chunks) {
            if (d.getId() != null) chunkIds.add(d.getId());
        }
        if (vectorStoreService != null && !chunkIds.isEmpty()) {
            vectorStoreService.deleteByRef(com.sparkora.ai.vector.VectorDomain.CAR.name(), chunkIds);
        }
        chunkMapper.delete(new QueryWrapper<CarChunkEntity>().eq("model_id", modelId));
    }

    /** 插入块 + store 向量(调用方已处事务内;不新增代理边界)。 */
    private void persistCarChunkInline(CarChunkEntity chunk, String vec) {
        chunk.setCreatedAt(LocalDateTime.now());
        chunk.setUpdatedAt(LocalDateTime.now());
        chunkMapper.insert(chunk);
        if (vectorStoreService != null) {
            vectorStoreService.upsert(com.sparkora.ai.vector.VectorDomain.CAR.name(), chunk.getId(),
                    chunk.getModelId(), chunk.getChunkType(), chunk.getModelName(), true,
                    embeddingClient.modelName(), chunk.getChunkText(), vec);
        }
    }

    /** 删除某车型的全部文档块 + 向量。 */
    @Transactional
    public void deleteByModel(Long modelId) {
        deleteByModelInternal(modelId);
    }

    /**
     * 持久化单个块 + 向量(先插块行拿 id,再写 store)——独立事务边界(09-27 统一)。
     * 10-21 起 {@link #rebuildForModel} 改用两阶段 {@link #replaceChunks};本方法保留给
     * 单块写入场景/单测(向量失败时块行一并回滚,不留孤儿块)。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void persistCarChunk(CarChunkEntity chunk, String vec) {
        chunk.setCreatedAt(LocalDateTime.now());
        chunk.setUpdatedAt(LocalDateTime.now());
        chunkMapper.insert(chunk);
        // 10-03 E6:旧向量表已退役,只写单表 store
        if (vectorStoreService != null) {
            vectorStoreService.upsert(com.sparkora.ai.vector.VectorDomain.CAR.name(), chunk.getId(),
                    chunk.getModelId(), chunk.getChunkType(), chunk.getModelName(), true,
                    embeddingClient.modelName(), chunk.getChunkText(), vec);
        }
    }

    /** 购车权益块(按条切)。 */
    private List<CarChunkEntity> buildRightsChunks(CarModelEntity m) {
        List<CarChunkEntity> out = new ArrayList<>();
        if (m.getCarRights() == null) return out;
        try {
            JsonNode rights = json.readTree(m.getCarRights());
            JsonNode content = rights.path("content");
            if (content.isArray()) {
                int i = 0;
                for (JsonNode c : content) {
                    String text = c.asText();
                    if (text.isBlank()) continue;
                    CarChunkEntity d = new CarChunkEntity();
                    d.setModelId(m.getId());
                    d.setChunkType("RIGHTS");
                    d.setChunkText("车型：" + nv(m.getName()) + " 购车权益：" + text);
                    d.setSortOrder(100 + i++);
                    out.add(d);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static String nv(String s) { return s == null || s.isBlank() ? "—" : s; }

    /**
     * 清洗值展示文本(块内「参数名：值」的值部分)。
     * 优先清洗主值(clean.param_value);缺失回退原始值(rawValue)。
     * NUMBER/LIST 类型且值本身不含单位时拼接单位(如 2820→2820mm),让块文本自带量纲、利于向量检索对齐。
     * ENUM(有/无/可选装)与 STRING 保持原样不拼单位。
     */
    static String cleanDisplay(CarParamCleanEntity c) {
        String v = c.getParamValue();
        if (v == null || v.isBlank()) v = c.getRawValue();
        if (v == null || v.isBlank()) return null;
        String unit = c.getUnit();
        String type = c.getValueType();
        boolean numericLike = "NUMBER".equals(type) || "LIST".equals(type);
        if (numericLike && unit != null && !unit.isBlank() && !v.contains(unit)) {
            return v + unit;
        }
        return v;
    }
}

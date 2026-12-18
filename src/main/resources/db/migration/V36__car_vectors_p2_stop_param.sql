-- =============================================================================
-- 11-30-car-vectors-p2：停写参数/车型信息向量块，清理存量（设计文档 §10.2 决策）
--
-- 背景：配置/价格类问题已由结构化事实层（CarFactService）确定性回答，参数向量块
-- （PARAM_GROUP）与车型信息块（MODEL_INFO）不再参与事实回答，只会：
--   1) 占用 embedding 配额与重嵌成本（P2 目标：CAR 参数向量行归零、重嵌量降 ≥70%）；
--   2) 参数块只取第一个版本，本身就不完整，容易给生成链路注入错版本数值。
--
-- 代码侧：CarChunkService 只保留叙述性块 RIGHTS（购车权益）；生成链路改注入 FactCard。
-- 本迁移只清理存量：vector_store 中 CAR 域 PARAM_GROUP/MODEL_INFO 行物理删除，
-- sparkora_car_chunk 对应行逻辑删除（保留历史可回溯）。
-- =============================================================================

delete from vector_store
 where metadata->>'domain' = 'CAR'
   and metadata->>'chunkType' in ('PARAM_GROUP', 'MODEL_INFO');

update sparkora_car_chunk
   set deleted = 1,
       updated_at = now()
 where deleted = 0
   and chunk_type in ('PARAM_GROUP', 'MODEL_INFO');

package com.sparkora.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sparkora.domain.entity.CarParamCleanEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

public interface CarParamCleanMapper extends BaseMapper<CarParamCleanEntity> {

    /**
     * 参数键 × 出现广度（版本数/车型数）+ 代表值类型（11-28-car-dict-scoring）。
     * 用于字典三层治理的缺口审计与长尾归类：按广度排序才知道哪些键值得人工策展。
     */
    @Select("select param_key as \"paramKey\", min(value_type) as \"valueType\", "
            + "count(distinct version_id) as \"versions\", count(distinct model_id) as \"models\" "
            + "from sparkora_car_param_clean "
            + "where deleted = 0 and param_key is not null "
            + "group by param_key")
    List<Map<String, Object>> keyStats();

    /** 单车型各版本的清洗行数（同步终态闸门：按 version 统计「有没有参数」）。 */
    @Select("select version_id as \"versionId\", count(*) as \"cnt\" "
            + "from sparkora_car_param_clean "
            + "where model_id = #{modelId} and deleted = 0 and version_id is not null "
            + "group by version_id")
    List<Map<String, Object>> countByVersion(@Param("modelId") Long modelId);
}

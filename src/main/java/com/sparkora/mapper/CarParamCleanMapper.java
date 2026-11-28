package com.sparkora.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sparkora.domain.entity.CarParamCleanEntity;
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
}

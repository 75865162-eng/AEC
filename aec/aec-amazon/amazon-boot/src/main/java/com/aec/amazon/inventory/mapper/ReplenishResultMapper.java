package com.aec.amazon.inventory.mapper;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.aec.amazon.inventory.pojo.dto.ReplenishResultDTO;
import com.aec.amazon.inventory.pojo.vo.ReplenishResultVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

/**
 * 补货建议结果 Mapper（页面查询 + 计算写入 + 统计）。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Mapper
public interface ReplenishResultMapper {

    /** 批量写入/更新计算结果（uk_product 冲突时覆盖）。 */
    int batchUpsert(@Param("list") List<ReplenishResultVo> list);

    /** 主页面分页查询。 */
    IPage<ReplenishResultVo> selectResultPage(Page<?> page, @Param("param") ReplenishResultDTO param);

    /** 列表（不分页，供父SKU聚合后手工分页）。 */
    List<ReplenishResultVo> selectResultList(@Param("param") ReplenishResultDTO param);

    /** 详情追溯。 */
    ReplenishResultVo selectById(@Param("id") Long id);

    /** 顶部统计卡片（与当前筛选条件一致）。 */
    Map<String, Object> selectSummary(@Param("param") ReplenishResultDTO param);
}

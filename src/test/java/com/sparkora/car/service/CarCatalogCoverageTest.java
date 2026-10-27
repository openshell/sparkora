package com.sparkora.car.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.ai.vector.VectorStoreService;
import com.sparkora.car.client.BydCmsClient;
import com.sparkora.car.client.EmbeddingClient;
import com.sparkora.car.client.SourceUnavailableException;
import com.sparkora.car.dto.CatalogCoverageDto;
import com.sparkora.domain.entity.CarModelEntity;
import com.sparkora.mapper.CarChunkMapper;
import com.sparkora.mapper.CarModelMapper;
import com.sparkora.mapper.CarParamCleanMapper;
import com.sparkora.mapper.CarParamGroupMapper;
import com.sparkora.mapper.CarParamMapper;
import com.sparkora.mapper.CarVersionMapper;
import com.sparkora.mapper.ImageAssetMapper;
import com.sparkora.service.ImageService;
import com.sparkora.storage.ImageStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 车型目录覆盖率差集单测(10-27-car-catalog-coverage R1):
 * 目录新增/库内多余/两边一致/目录异常透传/goods_id 空值跳过,均不写库。
 */
@ExtendWith(MockitoExtension.class)
class CarCatalogCoverageTest {

    @Mock BydCmsClient client;
    @Mock CarModelMapper modelMapper;
    @Mock CarVersionMapper versionMapper;
    @Mock CarParamGroupMapper groupMapper;
    @Mock CarParamMapper paramMapper;
    @Mock CarParamCleanMapper cleanMapper;
    @Mock CarChunkService docService;
    @Mock CarCleanService cleanService;
    @Mock CarChunkMapper chunkMapper;
    @Mock ImageAssetMapper imageMapper;
    @Mock ImageStorage imageStorage;
    @Mock ImageService imageService;
    @Mock EmbeddingClient embeddingClient;
    @Mock VectorStoreService vectorStoreService;

    private final ObjectMapper json = new ObjectMapper();
    CarModelService service;

    @BeforeEach
    void setUp() {
        service = new CarModelService(client, modelMapper, versionMapper, groupMapper, paramMapper,
                cleanMapper, docService, cleanService, chunkMapper, imageMapper, imageStorage,
                json, imageService, embeddingClient, vectorStoreService);
    }

    private static CarModelEntity row(String goodsId) {
        CarModelEntity m = new CarModelEntity();
        m.setGoodsId(goodsId);
        return m;
    }

    private static String catalogJson(String... entries) {
        return "[" + String.join(",", entries) + "]";
    }

    @Test
    void 目录新增_库内缺两款_按目录顺序返回明细() throws Exception {
        when(client.goodsList()).thenReturn(json.readTree(catalogJson(
                "{\"id\":\"156\",\"name\":\"汉EV\",\"salesNetworkName\":\"王朝\",\"price\":\"20万\",\"img\":\"https://cdn/156.png\"}",
                "{\"id\":165,\"name\":\"第三代秦PLUS DM-i\",\"salesNetworkName\":\"王朝\",\"price\":\"8万\",\"img\":\"https://cdn/165.png\"}",
                "{\"id\":\"10060\",\"name\":\"第二代海鸥\",\"salesNetworkName\":\"海洋\",\"price\":\"7万\",\"img\":\"https://cdn/10060.png\"}")));
        when(modelMapper.selectList(any())).thenReturn(List.of(row("156")));

        CatalogCoverageDto out = service.coverage();

        assertEquals(3, out.catalogCount());
        assertEquals(1, out.modelCount());
        assertEquals(2, out.missingCount());
        assertEquals(List.of("165", "10060"), out.missing().stream().map(CatalogCoverageDto.MissingItem::goodsId).toList());
        assertEquals("第三代秦PLUS DM-i", out.missing().get(0).name());
        assertEquals("王朝", out.missing().get(0).salesNetworkName());
        assertEquals("8万", out.missing().get(0).price());
        assertEquals("https://cdn/165.png", out.missing().get(0).img());
        verify(modelMapper, never()).insert(any(CarModelEntity.class));
        verify(modelMapper, never()).updateById(any(CarModelEntity.class));
    }

    @Test
    void 库内多余不影响差集() throws Exception {
        when(client.goodsList()).thenReturn(json.readTree(catalogJson(
                "{\"id\":\"156\",\"name\":\"汉EV\"}")));
        when(modelMapper.selectList(any())).thenReturn(List.of(row("156"), row("999")));

        CatalogCoverageDto out = service.coverage();

        assertEquals(1, out.catalogCount());
        assertEquals(2, out.modelCount());
        assertEquals(0, out.missingCount());
        assertTrue(out.missing().isEmpty());
    }

    @Test
    void 两边一致_缺零款() throws Exception {
        when(client.goodsList()).thenReturn(json.readTree(catalogJson(
                "{\"id\":\"156\",\"name\":\"汉EV\"}",
                "{\"id\":\"10060\",\"name\":\"第二代海鸥\"}")));
        when(modelMapper.selectList(any())).thenReturn(List.of(row("156"), row("10060")));

        CatalogCoverageDto out = service.coverage();

        assertEquals(2, out.catalogCount());
        assertEquals(2, out.modelCount());
        assertEquals(0, out.missingCount());
    }

    @Test
    void 目录异常_原样透传_不冒充空差集() throws Exception {
        when(client.goodsList()).thenThrow(new SourceUnavailableException("官网目录响应异常", "catalog data 不是数组"));

        assertThrows(SourceUnavailableException.class, () -> service.coverage());
        verify(modelMapper, never()).selectList(any());
    }

    @Test
    void goodsId为空或空白_库内跳过_目录缺失id不计入明细() throws Exception {
        when(client.goodsList()).thenReturn(json.readTree(catalogJson(
                "{\"id\":\"156\",\"name\":\"汉EV\"}",
                "{\"name\":\"无 id 目录项\"}",
                "{\"id\":\"165\",\"name\":\"第三代秦PLUS DM-i\"}")));
        when(modelMapper.selectList(any())).thenReturn(List.of(row(null), row(""), row("  "), row("156")));

        CatalogCoverageDto out = service.coverage();

        assertEquals(3, out.catalogCount());
        assertEquals(4, out.modelCount());
        assertEquals(1, out.missingCount());
        assertEquals("165", out.missing().get(0).goodsId());
        assertNull(out.missing().get(0).price());
        assertEquals(Set.of("156"), service.knownGoodsIds());
    }
}

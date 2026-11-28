package com.sparkora.qa.service;

import com.sparkora.car.fact.CarFactService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 意图路由单测（规则版，不连库/AI）。 */
class QaIntentRouterTest {

    private CarFactService factService;
    private QaIntentRouter router;

    @BeforeEach
    void setUp() {
        factService = mock(CarFactService.class);
        router = new QaIntentRouter(factService);
    }

    private void model(long id) {
        when(factService.resolveModelId(anyString())).thenReturn(Optional.of(id));
    }

    @Test
    void compareQuestionRoutesToCompare() {
        model(61L);
        when(factService.matchTrimIds(anyLong(), anyString())).thenReturn(List.of());
        QaIntentRouter.Route r = router.route("比亚迪第三代唐EV不同版本有何区别？");
        assertEquals(QaIntentRouter.Intent.COMPARE, r.intent());
        assertEquals(61L, r.modelId());
        assertTrue(r.isFact());
    }

    @Test
    void valueQuestionRoutesToLookupWithTrimAndKeys() {
        model(61L);
        when(factService.matchTrimIds(anyLong(), anyString())).thenReturn(List.of(465L));
        when(factService.matchKeys(anyString())).thenReturn(List.of("电池电量"));
        QaIntentRouter.Route r = router.route("850KM尊荣型电池多大");
        assertEquals(QaIntentRouter.Intent.FACT_LOOKUP, r.intent());
        assertEquals(List.of(465L), r.trimIds());
        assertTrue(r.keys().contains("电池电量"));
    }

    @Test
    void valueQuestionRoutesToRank() {
        model(61L);
        when(factService.matchTrimIds(anyLong(), anyString())).thenReturn(List.of());
        QaIntentRouter.Route r = router.route("第三代唐EV性价比最高的版本是哪个？");
        assertEquals(QaIntentRouter.Intent.RANK, r.intent());
    }

    @Test
    void compoundCompareAndRankPrefersRank() {
        model(61L);
        when(factService.matchTrimIds(anyLong(), anyString())).thenReturn(List.of());
        QaIntentRouter.Route r = router.route("比亚迪第三代唐EV不同版本有何区别？性价比最高的版本是哪个？");
        assertEquals(QaIntentRouter.Intent.RANK, r.intent());
    }

    @Test
    void narrativeQuestionDoesNotUseFacts() {
        model(61L);
        when(factService.matchTrimIds(anyLong(), anyString())).thenReturn(List.of());
        when(factService.matchKeys(anyString())).thenReturn(List.of());
        QaIntentRouter.Route r = router.route("第三代唐EV最近有什么新闻");
        assertEquals(QaIntentRouter.Intent.NARRATIVE, r.intent());
        assertFalse(r.isFact());
    }

    @Test
    void unknownModelFallsBackToNone() {
        when(factService.resolveModelId(anyString())).thenReturn(Optional.empty());
        QaIntentRouter.Route r = router.route("今天天气怎么样");
        assertEquals(QaIntentRouter.Intent.NONE, r.intent());
        assertFalse(r.isFact());
    }
}

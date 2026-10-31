package com.sparkora.deep.service;

import com.sparkora.ai.PromptTemplateLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 10-27-ai-flavor-writing P1(R10/design D8):few-shot 语感样本文件的资产约束。
 *
 * <p>样本不得含阿拉伯数字/汽车品牌车型,避免被模型复用进正文触发数值白名单;
 * 必须显式声明「只学语气」「不得复用」,并示范 bad→good 与节奏。
 */
class FewShotTemplateTest {

    private static final String[] PATHS = {
            "deep/write-fewshot-a.st",
            "deep/write-fewshot-b.st"
    };

    @Test
    void 样本文件不含数字与汽车专名() {
        for (String path : PATHS) {
            String text = PromptTemplateLoader.load(path);
            // version 头允许 v1;正文(首行之后)不得含阿拉伯数字
            String body = text.contains("\n") ? text.substring(text.indexOf('\n') + 1) : text;
            assertFalse(body.matches("(?s).*\\d.*"), "样本正文不得含阿拉伯数字: " + path);
            for (String banned : new String[]{"比亚迪", "秦", "汉", "唐", "宋", "海豹", "海狮", "车型", "汽车"}) {
                assertFalse(text.contains(banned), "样本不得出现汽车专名/品牌: " + banned + " @ " + path);
            }
        }
    }

    @Test
    void 样本文件含只学语气与不得复用声明() {
        for (String path : PATHS) {
            String text = PromptTemplateLoader.load(path);
            assertTrue(text.contains("只学语气"), "缺少「只学语气」声明: " + path);
            assertTrue(text.contains("不得复用"), "缺少「不得复用」声明: " + path);
            assertTrue(text.contains("事实、数字、比喻或专有名词"), "不得复用范围不完整: " + path);
            assertTrue(text.contains("与下方铁律冲突时以铁律为准"), "缺少规则优先级声明: " + path);
            assertTrue(text.contains("【坏例一】") && text.contains("【好例一】")
                            && text.contains("【坏例二】") && text.contains("【好例二】"),
                    "应含两组 bad→good: " + path);
            assertTrue(text.contains("【节奏样本】"), "应含节奏样本: " + path);
        }
    }
}

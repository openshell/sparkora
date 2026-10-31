-- 10-27-ai-flavor-writing P1a(R11):版本写作档案快照。
-- 记录生成时的 writing options / 投影 stats / 实际 few-shot 套,供版本卡展示与复查。
-- 可空,无回填(历史版本 NULL = 旧版)。
ALTER TABLE sparkora_article_version ADD COLUMN write_profile TEXT;
COMMENT ON COLUMN sparkora_article_version.write_profile IS '写作档案 JSON {materialMode,fewShot,fewShotSet,stats}(10-27 P1a);旧版 NULL';

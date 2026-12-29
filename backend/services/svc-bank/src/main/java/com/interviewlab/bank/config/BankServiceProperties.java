package com.interviewlab.bank.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * svc-bank 业务配置（07 §4.4 / §5，词表配置化可维护；M6 起可迁 sys_config 接管）。
 *
 * <ul>
 *   <li>{@code import.maxQuestionsPerFile}：单文件题数上限（07 §2.1 F3，默认 100，
 *       对应 sys_config 键 import.max-questions-per-file）；</li>
 *   <li>{@code qc.highfreqWhitelist}：高频准入白名单（07 §4.4，R05 依据）——
 *       key=岗位 code，value=该岗位内允许挂 frequency=1 的知识点 slug；
 *       冻结默认值：Java 32 节点 / 前端 24 节点，在 application.yml 显式声明；</li>
 *   <li>{@code qc.siteWords}：R01 题库站点名词表（07 §5，沿用 1.0 validate-seeds.js 口径）；</li>
 *   <li>{@code qc.versionAssertWords}：R07 版本断言词表（07 §5「词表配置化」）。</li>
 * </ul>
 *
 * <p>说明：B6 随机抽题上限为 05 契约冻结值（count 1~50），由
 * {@code QuestionQueryService.RANDOM_MAX} 常量承载，不做配置项（rev「死配置」清理：
 * 原随机抽题上限配置从未被读取，已删除）。</p>
 */
@ConfigurationProperties(prefix = "v2.bank")
public class BankServiceProperties {

    private final Import importCfg = new Import();

    private final Qc qc = new Qc();

    public Import getImportCfg() {
        return importCfg;
    }

    public Qc getQc() {
        return qc;
    }

    public static class Import {

        /** 单文件题数上限（07 F3，超限整文件拒绝）。 */
        private int maxQuestionsPerFile = 100;

        public int getMaxQuestionsPerFile() {
            return maxQuestionsPerFile;
        }

        public void setMaxQuestionsPerFile(int maxQuestionsPerFile) {
            this.maxQuestionsPerFile = maxQuestionsPerFile;
        }
    }

    public static class Qc {

        /** R05：frequency=1 准入白名单（position → 知识点 slug 集）。 */
        private Map<String, List<String>> highfreqWhitelist = new LinkedHashMap<>();

        /** R01：站点名词表（配置化，默认值 application.yml 与 1.0 validate-seeds.js 同口径）。 */
        private List<String> siteWords = new ArrayList<>();

        /** R07：版本断言前缀词表（JDK/Java/Spring Boot/Vue/Node/React/TypeScript…）。 */
        private List<String> versionAssertWords = new ArrayList<>();

        public Map<String, List<String>> getHighfreqWhitelist() {
            return highfreqWhitelist;
        }

        public void setHighfreqWhitelist(Map<String, List<String>> highfreqWhitelist) {
            this.highfreqWhitelist = highfreqWhitelist;
        }

        public List<String> getSiteWords() {
            return siteWords;
        }

        public void setSiteWords(List<String> siteWords) {
            this.siteWords = siteWords;
        }

        public List<String> getVersionAssertWords() {
            return versionAssertWords;
        }

        public void setVersionAssertWords(List<String> versionAssertWords) {
            this.versionAssertWords = versionAssertWords;
        }
    }
}

# vendor 锁定记录

## skywalking-client-js@1.0.0（Apache License 2.0）

| 项 | 值 |
| --- | --- |
| 精确版本 | `skywalking-client-js@1.0.0`（npm dist-tags latest 为 1.1.0，本实验按设计锁定 1.0.0） |
| 来源 | npm registry 官方 tarball：`https://registry.npmjs.org/skywalking-client-js/-/skywalking-client-js-1.0.0.tgz` |
| tarball SRI（registry `dist.integrity`） | `sha512-mt66eJH7bcb+CZU9tyc+WarIeshykOjTKAFJip/uj7jv2Q3oQEt7rkMvyc1ryTVLSHCCWgHTLfoOqz78fOHCWw==` |
| tarball SHA256 | `6635d359ce67cff8bfe59a610e4df52da8b1b3120f87e282f4d6d25a3461aafd` |
| tarball npm shasum | `094610138cd782df65c7f40fdeaa9983601ed49d` |
| `skywalking-client-js-1.0.0.js` SHA256 | `70cdc481e1835bf96eec0e5ba5c76a11d19b7d3548d885e825b9eec9e3abe552` |
| `skywalking-client-js-1.0.0.js` 大小 | 205004 字节（即包内 `lib/index.js` webpack 产物，`js-base64` 已内联，无运行时第三方依赖） |
| `LICENSE` SHA256 | `dcea10c83f859de2ef34b6c52ff9f6c1fbd551cdc317048dd6ee3c3d5ddc859c` |
| `NOTICE` SHA256 | `5601fc33f678500c7ef7758eedd46fa4613969a629505ddade0f1857b1d28168` |
| 锁定时间 | 2026-12-27（本地验证基线 114cdcb2） |

## 使用方式

页面仅经本地代理白名单以 `<script src="./vendor/skywalking-client-js-1.0.0.js" defer>` 引用；**严禁**在 HTML 中引用任何外部 CDN。压缩产物不含许可证 banner，故按 Apache-2.0 要求随附本目录的 `LICENSE` 与 `NOTICE` 副本。

## 校验与重建

```bash
node --test ../proxy-server.test.mjs   # 末位用例核对本地文件 SHA256 是否仍为锁定值
# 如文件缺失需重建：从上表来源重新下载 tarball → 核对 SRI/SHA256 → 解包复制
# 包内 lib/index.js → 本目录 skywalking-client-js-1.0.0.js，并保留 LICENSE/NOTICE
```

实测期注记（来自对锁定产物的静态检视，供代理与页面实现对照）：
- segment 上报端点：`POST {collector}/v3/segments`（周期 XHR，`traceTimeInterval` 触发）+ `beforeunload` 时 `navigator.sendBeacon` 兜底。
- fetch 钩子在发送前注入 `sw8`（8 段、版本 1、Base64 字段）；`traceSDKInternal=false` 时 SDK 自身四类上报路径不生成 span、不注入 sw8。
- `enableSPA=false` 仍会触发一次 `/browser/perfData`（空载荷）与关闭时 `/browser/perfData/resources`——代理按白名单拒绝（perf 已关闭），见 trace-lab README。
- 选项 `useFmp` 在 1.0.0 中已移除（传 false 兼容占位）；`useWebVitals` 默认即 false。

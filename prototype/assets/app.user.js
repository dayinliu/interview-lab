/* ============================================================
   prototype · app.user.js —— 用户端数据与交互逻辑
   题库数据源：docs/07 §4（知识树配额）/ §4.4（高频白名单）/ §6（四道标杆样题全文）
   演示集：Java 22 题 + 前端 12 题（正式题库目标 Java 500 / 前端 300，见 01 §2 / 07 §7）
   学习闭环状态持久化于 localStorage（lab-proto-state-v1），抽屉内可一键重置。
   ============================================================ */
'use strict';

/* ================= 知识树（07 §4.1 / §4.2 权威配额） ================= */
var TAX = {
  java: { name: 'Java 后端', target: 500, locked: false, cats: [
    { slug: 'java-basics', name: 'Java 基础与语法', target: 55, nodes: [['data-types', '数据类型与运算', 10], ['string', '字符串', 10], ['oop', '面向对象', 12], ['exception', '异常', 8], ['generics', '泛型', 8], ['enum-annotation-reflection', '枚举注解与反射', 7]] },
    { slug: 'collections', name: '集合框架', target: 45, nodes: [['list-set', 'List 与 Set', 10], ['hashmap', 'HashMap 原理', 15], ['concurrent-hashmap', 'ConcurrentHashMap', 10], ['queue-and-others', '队列与其他', 10]] },
    { slug: 'concurrent', name: '并发编程', target: 75, nodes: [['thread-basics', '线程基础', 10], ['synchronized-lock', 'synchronized 与 Lock', 15], ['volatile-jmm', 'volatile 与 JMM', 12], ['thread-pool', '线程池', 15], ['aqs-cas', 'AQS 与 CAS', 10], ['concurrent-collections-tools', '并发容器与工具', 8], ['threadlocal', 'ThreadLocal', 5]] },
    { slug: 'jvm', name: 'JVM 与调优', target: 65, nodes: [['memory-areas', '内存区域', 12], ['class-loading', '类加载', 12], ['gc-collectors', 'GC 算法与收集器', 18], ['tuning-troubleshooting', '调优与故障排查', 15], ['jit', 'JIT 与优化', 8]] },
    { slug: 'mysql', name: 'MySQL 与存储', target: 55, nodes: [['index', '索引', 15], ['transaction-lock', '事务与锁', 15], ['sql-optimization', 'SQL 优化', 10], ['log-replication', '日志与主从', 10], ['architecture-concepts', '架构概念', 5]] },
    { slug: 'redis', name: 'Redis 与缓存', target: 45, nodes: [['redis-datatypes', '数据结构与应用', 12], ['persistence', '持久化', 8], ['cache-problems', '缓存三大问题', 12], ['distributed-lock-cluster', '分布式锁与集群', 13]] },
    { slug: 'spring', name: 'Spring 生态', target: 50, nodes: [['ioc-aop', 'IOC 与 AOP', 12], ['bean-lifecycle', 'Bean 生命周期', 10], ['spring-tx', '事务', 10], ['springboot-internals', 'SpringBoot 原理', 10], ['springmvc', 'SpringMVC', 8]] },
    { slug: 'distributed', name: '分布式与微服务', target: 45, nodes: [['distributed-theory', '理论基础', 8], ['rpc', 'RPC 与远程调用', 8], ['registry-config', '注册与配置中心', 8], ['gateway-ratelimit', '网关与限流', 10], ['tracing-observability', '链路追踪与可观测', 6], ['distributed-tx-idempotent', '分布式事务与幂等', 5]] },
    { slug: 'mq', name: '消息队列', target: 30, nodes: [['mq-basics', '核心概念', 10], ['reliable-delivery', '可靠性投递', 10], ['order-dedup', '顺序与重复消费', 10]] },
    { slug: 'design', name: '系统设计与场景', target: 35, nodes: [['scenario-design', '经典场景设计', 20], ['engineering-practices', '工程实践与协作', 15]] }
  ] },
  frontend: { name: '前端', target: 300, locked: false, cats: [
    { slug: 'html-css', name: 'HTML/CSS 基础', target: 45, nodes: [['semantics', '语义与规范', 8], ['box-model-bfc', '盒模型与 BFC', 10], ['flex-grid', 'Flex 与 Grid', 12], ['responsive', '响应式与适配', 10], ['animation', '动画', 5]] },
    { slug: 'js-core', name: 'JavaScript 核心', target: 65, nodes: [['types-scope', '类型与作用域', 12], ['prototype-closure', '原型与闭包', 12], ['event-loop', '异步与事件循环', 15], ['this-context', 'this 与执行上下文', 8], ['es6-features', 'ES6+ 新特性', 10], ['handwritten', '手写实现', 8]] },
    { slug: 'typescript', name: 'TypeScript', target: 25, nodes: [['ts-type-system', '类型系统', 10], ['ts-generics-tools', '泛型与工具类型', 10], ['ts-engineering', '工程与配置', 5]] },
    { slug: 'vue3', name: 'Vue 3 生态', target: 55, nodes: [['reactivity', '响应式原理', 12], ['component-communicate', '组件与通信', 12], ['composition-api', '组合式 API', 12], ['router-pinia', '路由与状态', 10], ['vue-performance', '性能优化', 9]] },
    { slug: 'browser-network', name: '浏览器与网络', target: 45, nodes: [['browser-render', '渲染原理', 10], ['browser-events', '事件机制', 8], ['http-https', 'HTTP 与 HTTPS', 12], ['cache-storage', '缓存与存储', 8], ['frontend-security', '前端安全', 7]] },
    { slug: 'engineering', name: '工程化与性能', target: 35, nodes: [['build-tools', '构建工具', 10], ['modules', '模块化', 6], ['fe-performance', '性能优化', 12], ['monitoring-analytics', '监控与埋点', 7]] },
    { slug: 'coding', name: '手写题与算法场景', target: 30, nodes: [['handwriting', '高频手写题', 18], ['algo-scenarios', '算法场景题', 12]] }
  ] },
  test: { name: '测试', target: 0, locked: true, cats: [
    { slug: 'test-basics', name: '测试基础', target: 0, nodes: [] }, { slug: 'functional', name: '功能与用例设计', target: 0, nodes: [] },
    { slug: 'automation', name: '自动化测试', target: 0, nodes: [] }, { slug: 'api-test', name: '接口测试', target: 0, nodes: [] },
    { slug: 'perf-test', name: '性能测试', target: 0, nodes: [] }
  ] },
  ops: { name: '运维', target: 0, locked: true, cats: [
    { slug: 'linux', name: 'Linux 基础', target: 0, nodes: [] }, { slug: 'network', name: '网络', target: 0, nodes: [] },
    { slug: 'docker', name: '容器', target: 0, nodes: [] }, { slug: 'k8s', name: '编排', target: 0, nodes: [] },
    { slug: 'cicd', name: 'CI-CD', target: 0, nodes: [] }, { slug: 'monitoring', name: '监控告警', target: 0, nodes: [] }
  ] }
};

/* 高频准入白名单（07 §4.4，R05 依据：frequency=1 仅允许挂以下节点） */
var WHITELIST = {
  java: ['data-types','string','oop','exception','list-set','hashmap','concurrent-hashmap','queue-and-others',
    'thread-basics','synchronized-lock','volatile-jmm','thread-pool','aqs-cas','threadlocal',
    'memory-areas','class-loading','gc-collectors','tuning-troubleshooting',
    'index','transaction-lock','sql-optimization','log-replication',
    'redis-datatypes','persistence','cache-problems','distributed-lock-cluster',
    'ioc-aop','bean-lifecycle','spring-tx','springboot-internals','distributed-theory','gateway-ratelimit'],
  frontend: ['box-model-bfc','flex-grid','responsive','types-scope','prototype-closure','event-loop','this-context',
    'es6-features','handwritten','ts-type-system','ts-generics-tools','reactivity','component-communicate',
    'composition-api','router-pinia','vue-performance','browser-render','browser-events','http-https',
    'cache-storage','frontend-security','build-tools','fe-performance','handwriting']
};

function catName(pos, slug) {
  var c = TAX[pos].cats.filter(function (x) { return x.slug === slug; })[0];
  return c ? c.name : slug;
}
function knName(pos, slug) {
  var all = [], i;
  TAX[pos].cats.forEach(function (c) { all = all.concat(c.nodes); });
  for (i = 0; i < all.length; i++) { if (all[i][0] === slug) { return all[i][1]; } }
  return slug;
}
var ST_NAME = { new: '未学', learn: '已学', review: '待复习', master: '已掌握' };
var ST_CLS = { new: '', learn: 'tag-success', review: 'tag-warning', master: 'tag-brand' };
function diffHtml(d) { return '<span class="diff d' + d + '">' + '●'.repeat(d) + ' ' + ['简单', '中等', '困难'][d - 1] + '</span>'; }
function freqHtml(f) { return '<span class="tag tag-freq' + f + '">' + ['', '高频', '常考', '拓展'][f] + '</span>'; }
function stTag(st) { return '<span class="tag ' + ST_CLS[st] + '">' + ST_NAME[st] + '</span>'; }

/* ================= 题库数据（07 §6 四道标杆样题为全 9 维准样） =================
   st: new 未学 / learn 已学 / review 待复习 / master 已掌握 */
var QS = [
{ id:'j-hashmap', pos:'java', cat:'collections', kn:'hashmap', d:2, f:1,
  title:'HashMap 在 JDK 7 和 JDK 8 中的实现有什么区别？',
  tags:['红黑树','扩容'], ent:['阿里巴巴'], views:3120, st:'learn', dt:'12-26',
  quick:'JDK 7 是数组+链表、头插法，扩容需重散列且并发扩容可能成环；JDK 8 改为数组+链表+红黑树，链表长度≥8 且数组长度≥64 才树化，改用尾插法，扩容按高低位拆分，减少了重散列开销。',
  deep:'JDK 7 采用数组+链表，插入链表头部，并发扩容时两个线程同时迁移可能形成环形链表，导致后续 get 死循环。JDK 8 引入三点变化：一是节点结构增加红黑树，单个桶冲突加剧（链表长度≥8 且 table 长度≥64）时树化，最坏查询从 O(n) 降为 O(logn)，树节点数≤6 时退化回链表；二是插入改为尾插法，保持原有顺序，杜绝并发扩容成环问题；三是扩容按 oldCap 位运算判断高低位，把链表拆成 lo/hi 两条，无需逐个重新计算 hash。需要注意：HashMap 本身仍非线程安全，JDK 8 只是消除了死循环这一种并发故障形态，数据覆盖丢失风险依然存在，并发场景应使用 ConcurrentHashMap。',
  cs:'本地缓存改造时曾用 HashMap 做简易缓存，压测中出现偶发数据丢失，排查发现是并发 put 覆盖；最终替换为 ConcurrentHashMap 并对热点 key 单独设置了过期策略。',
  code:'```java\nimport java.util.HashMap;\nimport java.util.Map;\n\n/** JDK 8 HashMap：扰动寻址 + key 不可变性演示（JDK 17 编译运行验证） */\npublic class HashMapDemo {\n    /** 与 HashMap.hash 一致：高 16 位异或低 16 位，让高位参与桶寻址 */\n    static int spread(int h) { return h ^ (h >>> 16); }\n    /** 桶下标 = spread(hash) & (cap-1)，容量恒为 2 的幂 */\n    static int bucket(int hash, int cap) { return spread(hash) & (cap - 1); }\n\n    /** 可变 key：id 参与 hashCode，put 后修改将导致寻址失效 */\n    static class MutableKey {\n        int id;\n        MutableKey(int id) { this.id = id; }\n        @Override public int hashCode() { return id; }\n        @Override public boolean equals(Object o) { return o instanceof MutableKey k && k.id == id; }\n    }\n\n    public static void main(String[] args) {\n        // 1) 扰动效果：高位差异改变桶下标（若无扰动两值低 4 位均为 1，都会落 1 号桶）\n        System.out.println(bucket(0x0001_0001, 16)); // 0\n        System.out.println(bucket(0x0002_0001, 16)); // 3\n        // 2) key 可变性陷阱：put 后修改参与 hashCode 的字段\n        Map<MutableKey, String> map = new HashMap<>();\n        MutableKey key = new MutableKey(1);\n        map.put(key, "v");\n        key.id = 18;                                    // 桶下标 1 -> 2\n        System.out.println(map.get(key));               // null：按新 hash 找 2 号桶，为空\n        System.out.println(map.get(new MutableKey(1))); // null：1 号桶有节点但 equals 已不相等\n    }\n}\n```',
  pit:'常见误区：认为 JDK 8 解决了 HashMap 的线程安全问题（只消除了成环死循环，put 覆盖丢数据仍在）；把树化阈值 8 说成「数组长度 8」；混淆树化前提（链表≥8 且 table≥64，否则优先扩容而非树化）；忽略 key 不可变性约定——用可变对象做 key 且 put 后修改参与 hashCode 的字段，get 将永远 miss。',
  fu:[ { q:'为什么树化阈值选 8，退化阈值是 6？', h:'泊松分布下单桶 8 个节点概率约亿分之六，8 是防极端的兜底；6 加缓冲避免频繁树化/退化抖动。' },
      { q:'ConcurrentHashMap 在 JDK 8 里怎么保证并发安全？', h:'CAS+synchronized 锁单个桶头节点，替代 JDK 7 的分段锁。' } ],
  ver:'JDK 7：数组+链表、头插、扩容重算 hash；JDK 8：红黑树、尾插、高低位拆分扩容。HashMap 从未支持并发，两版本都需外部同步。',
  rel:['concurrent-hashmap','list-set'] },

{ id:'j-threadpool', pos:'java', cat:'concurrent', kn:'thread-pool', d:2, f:1,
  title:'线程池的核心参数有哪些？提交一个任务后的执行流程是怎样的？',
  tags:['线程池','拒绝策略'], ent:['阿里巴巴','字节跳动'], views:2341, st:'learn', dt:'12-26',
  quick:'七参数：corePoolSize、maximumPoolSize、keepAliveTime、unit（时间单位）、workQueue、threadFactory、handler。执行流程：核心线程未满先建核心线程；满了先入队列；队列满了再建非核心线程直到最大值；线程数与队列都满才触发拒绝策略。',
  deep:'ThreadPoolExecutor 七个核心参数：corePoolSize 核心线程数、maximumPoolSize 最大线程数、keepAliveTime+unit 非核心线程空闲存活时间与时间单位、workQueue 任务队列（有界如 ArrayBlockingQueue、无界如 LinkedBlockingQueue、同步移交 SynchronousQueue）、threadFactory（命名与守护属性，排查必备）、RejectedExecutionHandler 拒绝策略（AbortPolicy 抛异常、CallerRunsPolicy 调用者执行、DiscardPolicy 丢弃、DiscardOldestPolicy 丢最旧、可自定义）。执行流程：提交任务后若运行线程数 < corePoolSize 直接新建核心线程执行；否则尝试入队；入队失败且线程数 < maximumPoolSize 则新建非核心线程；仍失败执行拒绝策略。注意顺序是「先入队再扩容」，与直觉的「先扩容再入队」相反。实践中禁止用 Executors 快捷方法：newFixedThreadPool 与 newSingleThreadExecutor 用无界队列可能堆积 OOM，newCachedThreadPool 最大线程数为 Integer.MAX_VALUE 可能创建海量线程；应手动 new ThreadPoolExecutor 并按任务类型定参数——CPU 密集取 N+1，IO 密集取 2N 左右并结合压测调整。',
  cs:'订单导出服务曾用 newFixedThreadPool(10)，大促期间队列无限堆积导致内存告警；改为有界队列+CallerRunsPolicy 后，堆积转为上游限速，服务恢复稳定。',
  code:'```java\nimport java.util.concurrent.ArrayBlockingQueue;\nimport java.util.concurrent.ThreadPoolExecutor;\nimport java.util.concurrent.TimeUnit;\nimport java.util.concurrent.atomic.AtomicInteger;\n\n/** 先入队再扩容演示：core=2, queue=2, max=4（JDK 17 编译运行验证） */\npublic class ThreadPoolDemo {\n    public static void main(String[] args) {\n        AtomicInteger seq = new AtomicInteger(1);\n        ThreadPoolExecutor pool = new ThreadPoolExecutor(\n                2, 4, 60, TimeUnit.SECONDS,\n                new ArrayBlockingQueue<>(2),\n                r -> new Thread(r, "demo-" + seq.getAndIncrement()),\n                new ThreadPoolExecutor.CallerRunsPolicy());\n        for (int i = 1; i <= 6; i++) {\n            final int id = i;\n            pool.execute(() -> {\n                System.out.println(Thread.currentThread().getName() + " run " + id);\n                try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }\n            });\n        }\n        pool.shutdown();\n    }\n}\n```',
  pit:'误区：以为队列满才扩容到 max（实际是先尝试入队，队满才扩）；把七个参数数漏 unit（时间单位）；认为 CallerRunsPolicy 一定安全（会拖慢调用线程，Web 场景可能反压到 Tomcat 线程池）；生产用 Executors 默认工厂导致线程名全是 pool-1-thread-N 无法排查。',
  fu:[ { q:'如何让核心线程也能被回收？', h:'allowCoreThreadTimeOut(true)。' },
      { q:'如何优雅关闭线程池？', h:'shutdown 停止接收并等待完成，配合 awaitTermination，超时再 shutdownNow 中断。' } ],
  ver:'线程池机制自 JDK 5 引入后长期稳定；JDK 21 引入虚拟线程（Project Loom），IO 密集型场景可用虚拟线程替代大容量线程池，但 CPU 密集仍适用传统线程池。',
  rel:['aqs-cas','threadlocal'] },

{ id:'j-chm', pos:'java', cat:'concurrent', kn:'concurrent-hashmap', d:2, f:1,
  title:'ConcurrentHashMap 在 JDK 8 里是怎么保证并发安全的？',
  tags:['CAS','锁粒度'], ent:['字节跳动'], views:1876, st:'review', dt:'12-25',
  quick:'JDK 8 用 CAS + synchronized 锁单桶头节点：桶为空时 CAS 插入，冲突时只锁该桶，替代 JDK 7 分段锁；扩容支持多线程协助迁移，size 用 baseCount+CounterCell 分散计数。',
  deep:'put 流程：先做 spread(hash) 扰动定位桶；桶为空直接 CAS 插入；桶头是 ForwardingNode 说明正在扩容，当前线程帮忙迁移（helpTransfer）；否则 synchronized 锁住头节点再做链表/红黑树插入。get 全程无锁，依赖 Node 的 val 与 next 的 volatile 语义保证可见性。size 用 baseCount 加 CounterCell 数组分散竞争（LongAdder 思路），返回弱一致统计值。扩容由单线程发起，其他线程写入时协助搬运，完成后整表切换。',
  cs:'网关本地黑白名单原先用 HashMap + synchronized 全表锁，压测锁竞争毛刺明显；换 ConcurrentHashMap 后吞吐提升约三成。',
  code:'```java\nimport java.util.concurrent.ConcurrentHashMap;\n\npublic class ChmDemo {\n    public static void main(String[] args) {\n        var map = new ConcurrentHashMap<String, Integer>();\n        map.putIfAbsent("uid:1", 100);            // 空桶 CAS 插入\n        map.computeIfAbsent("uid:2", k -> 200);   // 锁桶头节点后计算写入\n        System.out.println(map.get("uid:1"));     // 无锁读，volatile 可见性\n    }\n}\n```',
  pit:'误区：认为 CHM 锁整张表（只锁桶头节点）；认为 size() 是精确瞬时值（弱一致）；在 computeIfAbsent 里对同一 key 再做递归写操作可能死循环（JDK 9 修复）。',
  fu:[ { q:'key 和 value 为什么都不允许 null？', h:'并发下 get 返回 null 无法区分「不存在」还是「值为 null」，存在二义性。' },
      { q:'多线程扩容时读操作会阻塞吗？', h:'不会，读走 ForwardingNode 转发到新表，无锁。' } ],
  ver:'JDK 7 分段锁 Segment 继承 ReentrantLock；JDK 8 拆掉分段锁，改 CAS + synchronized 锁桶头节点，并引入红黑树与协助扩容。',
  rel:['hashmap','aqs-cas'] },

{ id:'j-volatile', pos:'java', cat:'concurrent', kn:'volatile-jmm', d:3, f:1,
  title:'volatile 能保证原子性吗？结合 JMM 说说它的两个语义。',
  tags:['JMM','可见性'], ent:['字节跳动'], views:1690, st:'review', dt:'12-24',
  quick:'不能。volatile 只保证可见性与有序性：写立即刷回主存并使其他核心缓存行失效，通过内存屏障禁止指令重排；count++ 这类「读-改-写」复合操作仍会被交错，需 AtomicLong 或锁。',
  deep:'JMM 规定线程操作的是工作内存副本。volatile 写：lock 前缀指令把值写回主存，并基于缓存一致性协议（MESI）使其他核心该缓存行失效；同时编译器在字节码层插入 StoreLoad 等内存屏障，保证 happens-before：volatile 写先行于后续 volatile 读。有序性上禁止把 volatile 写与其前后的普通读写重排。原子性缺口：i++ 实际是三步，两个线程各自读到旧值再写回就会丢更新，所以计数要用 AtomicInteger（CAS）或 synchronized。',
  cs:'开关位（如 running 标志）用 volatile 是正确场景；业务计数器曾误用 volatile 导致压测统计偏少，改为 LongAdder 后一致。',
  code:'```java\nimport java.util.concurrent.atomic.AtomicInteger;\n\npublic class VolatileDemo {\n    private static volatile boolean running = true; // 可见性 OK\n    private static volatile long count = 0;         // 原子性不够！\n    private static final AtomicInteger safe = new AtomicInteger();\n\n    public static void main(String[] args) throws Exception {\n        var t1 = new Thread(() -> { while (running) { } });\n        t1.start();\n        Thread.sleep(100);\n        running = false;                     // t1 立即感知退出\n        for (int i = 0; i < 1000; i++) { count++; safe.incrementAndGet(); }\n        System.out.println(count + " vs " + safe.get()); // 前者可能小于 1000\n    }\n}\n```',
  pit:'误区：把 volatile 当万能同步（无原子性、无互斥）；说「volatile 变量在主存不在缓存」这种模糊表述；混淆 synchronized 的三大性与 volatile 的两性。',
  fu:[ { q:'double/long 为什么要提 volatile？', h:'64 位读写历史上可能被拆成两次 32 位操作出现「字撕裂」，volatile 保证原子读写。' },
      { q:'CAS 的 ABA 问题怎么解决？', h:'版本号机制，如 AtomicStampedReference。' } ],
  ver:'JSR-133（Java 5）正式强化 volatile 与 happens-before 语义；JDK 9 VarHandle 提供更细粒度的内存序控制（plain/opaque/acquire-release）。',
  rel:['aqs-cas','synchronized-lock'] },

{ id:'j-synch', pos:'java', cat:'concurrent', kn:'synchronized-lock', d:3, f:1,
  title:'synchronized 的锁升级过程是怎样的？',
  tags:['锁升级','Mark Word'], ent:['阿里巴巴'], views:2105, st:'learn', dt:'12-26',
  quick:'对象锁状态记录在 Mark Word，随竞争升级：无锁 → 偏向锁（单线程重入，只记线程 ID）→ 轻量级锁（交替竞争，CAS 自旋）→ 重量级锁（激烈竞争，阻塞挂起走操作系统互斥量），升级后不可降级。',
  deep:'偏向锁：第一个线程获取时在 Mark Word 记录线程 ID，之后该线程重入只需比较 ID，几乎零成本；出现第二个线程竞争时撤销偏向（需要到达安全点），升级轻量级锁。轻量级锁：线程栈里建 Lock Record，CAS 把 Mark Word 换成指向 Lock Record 的指针；获取失败自旋少量次数，适合线程交替持有、持锁短的场景。自旋失败达到阈值（自适应自旋）膨胀为重量级锁：Mark Word 指向 ObjectMonitor，未抢到的线程阻塞挂起，由内核调度，上下文切换成本高但不再空耗 CPU。JDK 15 起偏向锁默认禁用（维护成本高于收益，自动调整繁琐），这是常见的版本追问点。',
  cs:'接口限流计数场景里锁竞争激烈，轻量级锁频繁自旋空转反而拉高 CPU，评估后直接按重量级语义处理并缩小临界区，吞吐更稳。',
  code:'```java\npublic class SyncDemo {\n    private final Object lock = new Object();\n    private int count = 0;\n\n    public void add() {\n        synchronized (lock) {      // 无锁 -> 偏向 -> 轻量 -> 重量 随竞争逐步升级\n            count++;\n        }                          // 缩小临界区：锁内只做必要操作\n    }\n}\n```',
  pit:'误区：说锁可以降级（对象级不可降级，GC 偏向撤销是特例）；忽略 JDK 15 已默认禁用偏向锁；把自旋说成「一直转」（自适应自旋有上限）；临界区里放 IO 等慢操作。',
  fu:[ { q:'偏向锁为什么被废弃？', h:'撤销要等安全点、维护状态机复杂，现代应用高并发下收益为负。' },
      { q:'synchronized 和 ReentrantLock 怎么选？', h:'默认 synchronized（JDK 6 后性能不差）；需要 tryLock/公平/多条件时用 ReentrantLock。' } ],
  ver:'JDK 6 引入偏向锁与轻量级锁、自适应自旋；JDK 15 JEP 374 默认禁用偏向锁（可 -XX:+UseBiasedLocking 临时回开）；JDK 21 Loom 不改变内置锁语义。',
  rel:['volatile-jmm','aqs-cas'] },

{ id:'j-tlocal', pos:'java', cat:'concurrent', kn:'threadlocal', d:3, f:2,
  title:'ThreadLocal 为什么会内存泄漏？正确用法是什么？',
  tags:['ThreadLocal','弱引用'], ent:['美团'], views:640, st:'new', dt:'12-20',
  quick:'ThreadLocalMap 的 key 是对 ThreadLocal 的弱引用，value 是强引用。线程长期存活（如池化线程）时 key 被 GC 回收变 null，但 value 经 Thread → ThreadLocalMap → Entry 的强引用链无法回收，形成泄漏；用完必须 remove()。',
  deep:'每个 Thread 持有一个 ThreadLocalMap，Entry 继承 WeakReference<ThreadLocal<?>>，即 key 弱引用、value 强引用。线程池场景线程不消亡，若不调用 remove：ThreadLocal 对象本身无强引用后被回收，key 变 null；value 仍被 Entry 强引用，且线程活着，value 就一直不可达外部的回收。set/get 过程中会探测并清理 key 为 null 的 stale entry（expungeStaleEntry），但这只是兜底不是保证。正确姿势：try/finally 中 finally remove()；用 InheritableThreadLocal 或阿里 TransmittableThreadLocal 传递上下文到池化子线程时要配合装饰器（TtlRunnable）避免上下文串线程。',
  cs:'链路追踪 traceId 用 ThreadLocal 存放，上线初期异步线程取不到值，接入线程池装饰器（包装 Runnable）后子任务也能拿到正确上下文。',
  code:'```java\npublic class TtlDemo {\n    private static final ThreadLocal<String> CTX = new ThreadLocal<>();\n\n    public static void main(String[] args) {\n        try {\n            CTX.set("trace-001");\n            System.out.println(CTX.get());\n        } finally {\n            CTX.remove();              // 池化线程必须显式清理，否则泄漏\n        }\n    }\n}\n```',
  pit:'误区：认为「key 是弱引用所以不会泄漏」（泄漏的是 value）；所有线程都 remove（只在池化/长生命周期线程必须）；父子线程传递直接用 ThreadLocal（拿不到，需 Inheritable/Transmittable 变体）。',
  fu:[ { q:'InheritableThreadLocal 在线程池里有什么坑？', h:'只在创建子线程时复制一次，池化线程复用旧值造成串数据；用 TTL 装饰。' } ],
  ver:'JDK 8 引入 withInitial 工厂；框架侧常用阿里 TransmittableThreadLocal 解决池化传递，属第三方增强不是 JDK 标准。',
  rel:['thread-pool','concurrent-collections-tools'] },

{ id:'j-btree', pos:'java', cat:'mysql', kn:'index', d:2, f:1,
  title:'MySQL 为什么用 B+ 树而不是 B 树 / 红黑树做索引？',
  tags:['索引','B+树'], ent:['腾讯'], views:2980, st:'learn', dt:'12-25',
  quick:'B+ 树矮胖（3~4 层可存千万行）、非叶子节点只存键不存数据使扇出更大、叶子节点成有序链表天然支持范围扫描与排序；红黑树是二叉的，树高随数据量线性增长、磁盘 IO 次数过多；B 树数据分散在所有节点，范围查询要回溯中序遍历。',
  deep:'索引设计的核心矛盾是磁盘 IO 次数。InnoDB 页 16KB，B+ 树非叶子节点只放键+指针，单页可放约 1200 个指针，2000 万行数据树高约 3 层，即一次查询最多 3 次页 IO，且根节点常驻内存。红黑树/AVL 是二叉结构，千万数据树高几十层，每层一次 IO 完全不可接受。对比 B 树：数据在所有节点，非叶子节点扇出变小、树更高；范围查询需要中序回溯；B+ 树叶子层用双向链表串起来，范围扫描就是顺序读叶子链，还能利用磁盘预读。哈希索引等值快但不支持范围与排序，Memory 引擎才默认用。',
  cs:'订单表按 user_id+created_at 建联合索引后，运营后台的「查某用户近一月订单」从全表扫描降为索引范围扫描，响应从秒级到毫秒级。',
  code:'```sql\n-- 联合索引：最左前缀 + 范围列放最后\nCREATE INDEX idx_user_time ON orders (user_id, created_at);\n-- 命中索引的范围查询（user_id 等值 + created_at 范围）\nSELECT id, amount FROM orders\n WHERE user_id = 10086 AND created_at >= \'2026-12-01\';\nEXPLAIN SELECT id, amount FROM orders WHERE user_id = 10086;  -- 观察 type/key/rows\n```',
  pit:'误区：说「索引越多越好」（写放大、优化器选错索引）；把 B+ 树层数说成随数据线性增长；混淆聚簇索引叶子存整行 vs 二级索引叶子存主键值（回表）。',
  fu:[ { q:'什么是回表、覆盖索引？', h:'二级索引拿主键再回聚簇索引取行是回表；查询列都在索引里即为覆盖，EXPLAIN Extra 出 Using index。' },
      { q:'索引什么情况会失效？', h:'对索引列做函数/运算、隐式类型转换、最左前缀断裂、like 前缀通配、OR 两侧无索引等。' } ],
  ver:'InnoDB 5.7 与 8.0 的 B+ 树结构一致；8.0 主要变化在索引侧是降序索引落地、隐藏索引（invisible index）便于安全下线。',
  rel:['transaction-lock','sql-optimization'] },

{ id:'j-mysql-rr', pos:'java', cat:'mysql', kn:'transaction-lock', d:3, f:1,
  title:'MySQL 的可重复读（RR）能完全避免幻读吗？',
  tags:['MVCC','间隙锁'], ent:['阿里巴巴'], views:1544, st:'review', dt:'12-23',
  quick:'快照读能（MVCC 沿 ReadView 读历史版本，看不到别的事务新插入的行）；当前读不能完全避免——update/delete 会读最新提交版本，InnoDB 用临键锁（行锁+间隙锁）挡住范围内插入，但绕过索引或部分语句仍可能幻读。',
  deep:'RR 下的两条路径：快照读走 MVCC，事务第一次快照读时生成 ReadView，之后都沿 m_ids/最小活跃 id/低水位判断版本可见性，因此同一事务内多次 select 结果一致。当前读（select for update / update / delete）读最新已提交版本，为防幻影行，InnoDB 在扫描范围内加临键锁（next-key = 记录锁+间隙锁），锁住已有行与行间空隙，阻止其他事务插入。缺口：一是一致性读升级——事务内先快照读后当前读，会看到新行（update 作用于幻影行后它变得可见）；二是间隙锁只作用于索引范围，条件无索引时退化为全表间隙锁甚至表锁，锁范围扩大反而更容易死锁。串行化级别才彻底消除。',
  cs:'对账作业用 select for update 批量锁区间，因条件列缺索引退化成大范围间隙锁，与写入事务互相等待出现死锁；补索引并改为分段处理后恢复。',
  code:'```sql\n-- 快照读：沿 ReadView，不产生锁\nSELECT * FROM account WHERE user_id = 1;\n-- 当前读：最新版本 + 临键锁防幻读\nSELECT * FROM account WHERE user_id = 1 FOR UPDATE;\nUPDATE account SET balance = balance - 100 WHERE id = 7;\n```',
  pit:'误区：一句「RR 完全避免幻读」；不知道间隙锁只在 RR 存在、RC 没有；忽略先读后写导致的一致性读升级；用无索引条件当前读造成锁全表。',
  fu:[ { q:'RC 和 RR 在锁上的核心差异？', h:'RC 无间隙锁、半一致性读，RR 有临键锁，所以 RR 并发插入更易死锁。' },
      { q:'MVCC 的 ReadView 里四个字段是什么？', h:'m_ids 活跃事务、min_trx_id、max_trx_id、creator_trx_id，配合高低水位判断可见性。' } ],
  ver:'MySQL 5.6/5.7/8.0 默认隔离级别均为 RR；8.0 保留 RR 默认值，官方文档明确 RR 对纯快照读防幻读、当前读靠 next-key lock。',
  rel:['index','log-replication'] },

{ id:'j-slowsql', pos:'java', cat:'mysql', kn:'sql-optimization', d:2, f:2,
  title:'一条慢 SQL 的排查与优化思路是怎样的？',
  tags:['执行计划'], ent:['美团'], views:890, st:'new', dt:'12-21',
  quick:'先定位（慢日志/explain）：看执行计划的 type、key、rows、Extra——全表扫描、错选索引、文件排序、临时表都是信号；再对症：补或改联合索引、改写 SQL 结构（避免 select * / 函数包列 / 深分页）、必要时走缓存或拆查询。',
  deep:'步骤：① slow_query_log 抓慢 SQL，按扫描行数与锁时间排序找头部；② EXPLAIN 看访问类型 type（const > ref > range > index > ALL）、实际用的 key 与预估 rows，Extra 里 Using filesort / Using temporary 是坏信号；③ 常见成因：缺索引或联合索引最左前缀断裂、隐式类型转换（字符串列传数字）、索引列被函数包裹、优化器统计失真选错索引（force index 验证）、深分页 limit 1000000,20；④ 优化手段：建/调联合索引（等值列在前、范围列在后，尽量覆盖索引免回表）、SQL 改写（延迟关联、游标分页 where id > ?）、大事务拆小、热点走 Redis；⑤ 验证：对比优化前后 explain 的 rows 与真实耗时，压测回归。',
  cs:'运营报表深分页拖垮主库，改为「子查询定位起始 id + 范围扫描」的游标分页后，查询时间从 12 秒降到 80 毫秒。',
  code:'```sql\n-- 深分页优化：延迟关联（先用覆盖索引定位主键，再回表取行）\nSELECT o.* FROM orders o\n JOIN (SELECT id FROM orders WHERE user_id = 1 ORDER BY created_at LIMIT 100000, 20) t ON o.id = t.id;\n-- 游标分页：记住上一页最后 id，避免大偏移\nSELECT * FROM orders WHERE user_id = 1 AND id < 98765 ORDER BY id DESC LIMIT 20;\n```',
  pit:'误区：只加索引不改写（深分页有索引也慢）；在索引列上写函数或运算；用 explain 的 rows 当真实值（是估算）；忽略隐式字符集/类型转换导致索引失效。',
  fu:[ { q:'Using filesort 一定走磁盘吗？', h:'不是，filesort 指排序动作可能内存完成，超 sort_buffer 才落盘临时文件。' },
      { q:'怎么发现线上慢 SQL？', h:'慢日志阈值 + performance_schema / 云监控，配合全量日志平台聚合 top 模板。' } ],
  ver:'MySQL 8.0 提供 EXPLAIN ANALYZE 输出真实执行耗时与行数；新增直方图统计改善优化器估算。',
  rel:['index','transaction-lock'] },

{ id:'j-redis3p', pos:'java', cat:'redis', kn:'cache-problems', d:2, f:1,
  title:'Redis 缓存穿透、击穿、雪崩的区别与应对方案？',
  tags:['缓存'], ent:['美团'], views:2650, st:'learn', dt:'12-24',
  quick:'穿透：查不存在的数据，缓存永远不命中打到库——布隆过滤器/空值缓存兜底；击穿：单个热点 key 过期瞬间并发打库——互斥重建或逻辑过期不过期物理键；雪崩：大量 key 同时过期或 Redis 宕机——过期时间加随机抖动、多级缓存、集群高可用与限流降级。',
  deep:'三者都是「缓存失效把压力传导到数据库」，但成因不同。穿透：请求的数据库根本没有（如恶意 id 遍历），缓存无法命中；应对：入口参数校验、布隆过滤器前置拦截（存在误差但快）、对查无结果也写短 TTL 空值缓存。击穿：某个高热点 key 在过期的一瞬间，大量并发同时回源；应对：① 互斥锁（setnx）只放一个线程重建，其余等待重读；② 逻辑过期——物理 key 不设 TTL，值里带过期时间，发现逻辑过期后异步刷新，读方返回旧值；雪崩：大批 key 同一时刻过期或实例整体不可用，数据库瞬时过载；应对：TTL 加随机抖动错峰、热点永续+异步更新、Redis 主从+哨兵/集群保证可用性、服务侧限流熔断降级兜底、多级缓存（本地 caffeine 前置）。',
  cs:'秒杀倒计时 key 曾在同一分钟批量到期引发雪崩式回源，TTL 加 0~300 秒随机并前置本地缓存后，数据库 QPS 峰值下降一个数量级。',
  code:'```java\n/* 互斥重建（击穿）：只放一个线程回源 */\nString val = redis.get(key);\nif (val == null) {\n    if (redis.setnx(lockKey, "1", 10, SECONDS)) {\n        try { val = loadDb(key); redis.set(key, val, 30, MINUTES); }\n        finally { redis.del(lockKey); }\n    } else { Thread.sleep(50); val = redis.get(key); }  // 稍后重读\n}\n```',
  pit:'误区：把击穿说成「很多 key」（那是雪崩）；空值缓存不设短 TTL（污染）；布隆过滤器当成精确判断（有误判率，只能挡「不存在」）。',
  fu:[ { q:'布隆过滤器为什么有误判？', h:'多个元素哈希位重叠，可能把不存在的判为存在；只会误放行不会误拦截。' },
      { q:'缓存与数据库一致性怎么处理？', h:'先更新库再删缓存（Cache Aside）+ 延迟双删/订阅 binlog 补偿。' } ],
  ver:'Redis 4.0 提供 LFU 淘汰策略（volatile-lfu / allkeys-lfu）缓解热点挤占；7.0 的 Function 替代部分 Lua 场景；缓存模式本身与版本无关。',
  rel:['redis-datatypes','distributed-lock-cluster'] },

{ id:'j-redislock', pos:'java', cat:'redis', kn:'distributed-lock-cluster', d:3, f:1,
  title:'Redis 分布式锁为什么要续期？看门狗是怎么实现的？',
  tags:['分布式锁'], ent:['字节跳动'], views:1320, st:'learn', dt:'12-22',
  quick:'锁设了过期时间防止持锁进程宕机后死锁，但业务可能超时未执行完锁先过期，别的线程进来造成并发冲突——看门狗在业务执行期间周期性把 TTL 续回满值，进程挂了没人续期锁自动过期，安全释放。',
  deep:'加锁：SET key uuid NX PX 30000 保证原子创建与过期。释放：Lua 脚本比对 uuid 是自己的锁才 DEL，防止误删他人锁。矛盾点：TTL 太短业务没做完锁先失效；TTL 太长宕机后资源长时间不可用。Redisson 看门狗解法：加锁不指定 leaseTime 时默认 30 秒，并启动定时任务每 1/3 TTL（10 秒）检查持锁状态，仍持有就把 TTL 续回 30 秒；客户端崩溃后心跳停止，锁到期自动释放。仍要清醒：主从切换瞬间锁可能在从节点尚未同步而丢失，RedLock 提案争议大，强一致诉求应换 ZooKeeper/etcd 或数据库乐观锁兜底。',
  cs:'定时任务集群曾因 GC 停顿超过锁 TTL 出现双跑，接入看门狗续期 + 任务表状态机幂等后，双跑与重复扣减都消失。',
  code:'```java\nimport org.redisson.api.RLock;\nimport java.util.concurrent.TimeUnit;\n\nRLock lock = redisson.getLock("order:close:" + orderId);\nif (lock.tryLock(5, TimeUnit.SECONDS)) {   // 不传 leaseTime => 启用看门狗\n    try {\n        closeOrder(orderId);                // 执行中每 10s 自动续到 30s\n    } finally {\n        lock.unlock();                      // Lua 比对 uuid 防误删\n    }\n}\n```',
  pit:'误区：先 GET 再 DEL 两步释放（必须 Lua 原子）；setNX 后另设 EXPIRE 两步（宕机间隙产生永生锁）；认为 Redis 锁绝对可靠（主从切换可丢锁）。',
  fu:[ { q:'RedLock 为什么有争议？', h:'依赖时钟假设与跨实例加锁顺序，Martin Kleppmann 与 antirez 的论战结论：不能当绝对正确锁用。' },
      { q:'锁等待和自旋的区别？', h:'tryLock 带等待超时走订阅通知，自旋是轮询浪费 CPU；Redisson 用 pub/sub 唤醒。' } ],
  ver:'Redisson 3.x 看门狗默认 lockWatchdogTimeout=30s；Redis 7.0 支持 Function 与多部分 AOF，不影响锁语义。',
  rel:['cache-problems','redis-datatypes'] },

{ id:'j-redispersist', pos:'java', cat:'redis', kn:'persistence', d:2, f:2,
  title:'Redis 的 RDB 与 AOF 两种持久化怎么选？',
  tags:['持久化'], ent:[], views:720, st:'new', dt:'12-19',
  quick:'RDB 是定时全量快照，文件小恢复快但可能丢最后一段数据；AOF 记录写命令，appendfsync everysec 兜底最多丢 1 秒，文件大恢复慢；生产通常两者同开：AOF 保数据安全，RDB 冷备与快速恢复。',
  deep:'RDB：save 配置或 bgsave 触发 fork 子进程，利用写时复制（COW）在子进程里把内存快照落盘，主进程不停写；优点是紧凑的二进制文件、恢复直接载入；缺点是两次快照之间的写入在宕机时丢失。AOF：每条写命令追加日志，fsync 策略 always（不丢但慢）/ everysec（推荐，最多丢 1 秒）/ no（交给 OS）；文件膨胀靠 AOF 重写（bgrewriteaof，fork 后按当前内存最小命令集重写），4.0 起 RDB+增量混合持久化让重写后的文件头是 RDB、尾是增量命令，兼顾体积与完整性。选型：纯缓存可关 AOF 甚至只 RDB；有状态数据必须 everysec AOF + 定期 RDB 备份；恢复优先 AOF（更完整）。',
  cs:'容器化 Redis 曾只开 RDB，节点漂移后丢了几分钟会话数据；改为 AOF everysec + RDB 每日冷备到对象存储后满足恢复点目标。',
  code:'```bash\n# redis.conf 关键项\nappendonly yes\nappendfsync everysec            # 最多丢 1 秒\nsave 900 1                      # RDB 触发条件（15 分钟 1 次变更）\naof-use-rdb-preamble yes        # 4.0+ 混合持久化\n```',
  pit:'误区：说 bgsave 会卡住主线程（fork 瞬间有短暂停顿，落盘在子进程）；AOF always 策略当默认（性能差）；忽略 fork 在大内存实例上的页表复制开销。',
  fu:[ { q:'AOF 重写期间的新写入会丢吗？', h:'不会，重写缓冲记录增量，重写完成后原子替换文件。' },
      { q:'fork 慢怎么治理？', h:'控制实例内存规模、页表开销监控（latest_fork_usec）、大实例拆分。' } ],
  ver:'Redis 4.0 引入混合持久化与 LFU；7.0 将 AOF 整理为 Multi-Part（base + incr），重写机制更省内存。',
  rel:['redis-datatypes','cache-problems'] },

{ id:'j-bean', pos:'java', cat:'spring', kn:'bean-lifecycle', d:2, f:1,
  title:'谈谈 Spring Bean 的生命周期与作用域。',
  tags:['IOC'], ent:['阿里巴巴'], views:2210, st:'learn', dt:'12-23',
  quick:'实例化 → 属性填充（依赖注入）→ Aware 回调 → BeanPostProcessor 前置 → 初始化（InitializingBean/自定义 init）→ 后置处理 → 使用 → 销毁回调。作用域默认 singleton，还有 prototype、request、session 等。',
  deep:'完整链路：容器刷新时按 BeanDefinition 实例化（构造器/工厂方法）；populateBean 完成属性注入；invokeAwareMethods（BeanNameAware/BeanFactoryAware/ApplicationContextAware）；BeanPostProcessor.postProcessBeforeInitialization（@PostConstruct 在 CommonAnnotationBeanPostProcessor 这里触发）；afterPropertiesSet 与自定义 init-method；postProcessAfterInitialization——AOP 代理就在这一步由 AbstractAutoProxyCreator 生成，所以代理对象替换发生在初始化之后。销毁：容器关闭时 @PreDestroy → DisposableBean.destroy → destroy-method。作用域：singleton 容器唯一（注意单例注入 prototype 的失效问题，需 ObjectFactory/Provider）；prototype 每次获取新建且容器不管理其销毁；web 作用域依赖代理暴露。',
  cs:'排查过一个「@PostConstruct 里依赖为 null」的问题：原因是构造器里调用了本类方法而字段注入尚未发生；把初始化逻辑挪进 @PostConstruct 解决。',
  code:'```java\n@Component\npublic class OrderCache implements InitializingBean, DisposableBean {\n    @PostConstruct\n    public void warmUp() { /* 属性注入完成后预热 */ }\n\n    @Override\n    public void afterPropertiesSet() { /* 初始化回调链一环 */ }\n\n    @Override\n    public void destroy() { /* 容器关闭时清理资源 */ }\n}\n```',
  pit:'误区：把 @PostConstruct 说成构造阶段（在属性注入之后）；单例注入 prototype 不加 Provider 拿到同一个实例；以为循环依赖都能解（构造器循环依赖三级缓存也救不了，8.0 后默认关闭字段级循环依赖兜底）。',
  fu:[ { q:'AOP 代理在生命周期哪一步生成？', h:'BeanPostProcessor 后置处理阶段，AbstractAutoProxyCreator 包装原对象。' },
      { q:'三级缓存解决什么问题？', h:'字段/Setter 循环依赖：提前暴露早期引用或代理，构造器注入不适用。' } ],
  ver:'Spring 6 / Boot 3 默认禁用循环依赖（spring.main.allow-circular-references=false）；@PostConstruct 归 Jakarta 注解包。',
  rel:['ioc-aop','spring-tx'] },

{ id:'j-tx', pos:'java', cat:'spring', kn:'spring-tx', d:3, f:1,
  title:'哪些场景会导致 Spring 事务失效？',
  tags:['事务'], ent:['美团'], views:1180, st:'new', dt:'12-22',
  quick:'自调用（this 调用绕过代理）、方法非 public、异常被 try-catch 吞掉、抛检查型异常而 rollbackFor 未配置、类没被 Spring 管理、多线程内调用（事务绑定 ThreadLocal）、传播行为误配 NOT_SUPPORTED、存储引擎不支持事务（MyISAM）。',
  deep:'事务基于 AOP 代理：TransactionInterceptor 在目标方法前后开启/提交回滚。失效根因都围绕「没走代理」或「没触发回滚」：① this.method() 自调用走的是原始对象引用，切面不生效——解法：注入自身代理（AopContext.currentProxy()）或拆类；② CGLIB 无法代理 final/private 方法；③ 默认回滚规则只针对 RuntimeException 与 Error，检查型异常需 rollbackFor = Exception.class；④ catch 后不重抛等于告诉切面「正常返回」；⑤ @Transactional 类没加 @Component 或由 new 出来；⑥ 同类中事务方法被异步线程调用，连接与 ThreadLocal 绑定不到子线程；⑦ 传播行为配错（SUPPORTS/NOT_SUPPORTED 在无事务上下文时表现不同）；⑧ 底层引擎是 MyISAM 或库不支持事务。定位法：开 TRACE 日志看 Creating new transaction 是否出现。',
  cs:'账务冲正接口曾因自调用事务失效造成半提交，日志只回滚了一半；拆出独立事务 Service 后对账平账。',
  code:'```java\n@Service\npublic class AccountService {\n    @Transactional(rollbackFor = Exception.class)  // 显式覆盖检查型异常\n    public void transfer(Long from, Long to, long amt) {\n        deduct(from, amt);\n        add(to, amt);          // 若本类内 this.add() 调用则无事务！\n    }\n\n    @Transactional(propagation = Propagation.REQUIRES_NEW)\n    public void add(Long id, long amt) { /* 独立事务 */ }\n}\n```',
  pit:'误区：以为加了注解就有事务（必须走代理）；只写 @Transactional 不管 rollbackFor；在事务里发 RPC/写文件（长事务拖连接）。',
  fu:[ { q:'REQUIRES_NEW 什么场景用？', h:'主流程回滚不影响子操作落库，如失败日志记录。' },
      { q:'事务里发 MQ 怎么保证一致？', h:'事务提交后再发（TransactionSynchronization afterCommit）或本地消息表。' } ],
  ver:'Spring 6 起 AOT 环境对代理模式有额外约束；@Transactional 的 proxyTargetClass 默认 CGLIB（Boot 2.0 起）。',
  rel:['bean-lifecycle','ioc-aop'] },

{ id:'j-boot', pos:'java', cat:'spring', kn:'springboot-internals', d:2, f:1,
  title:'SpringBoot 自动装配的原理是什么？',
  tags:['自动装配'], ent:['字节跳动'], views:1740, st:'learn', dt:'12-21',
  quick:'@SpringBootApplication 聚合 @EnableAutoConfiguration，其 Import(AutoConfigurationImportSelector) 从 META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports 读全量配置类，经条件注解（@ConditionalOnClass/@ConditionalOnMissingBean 等）过滤后注册为 Bean——约定大于配置的落地机制。',
  deep:'启动链：SpringApplication.run → 推断应用类型 → 加载 ApplicationContext → refresh。自动装配发生在 refresh 的 invokeBeanFactoryPostProcessors：ConfigurationClassPostProcessor 解析主类上的 @Import，AutoConfigurationImportSelector 用 SpringFactoriesLoader 风格机制读取 imports 文件里的自动配置类名，先去重，再由 AutoConfigurationMetadata 与一组 ConditionEvaluator 过滤（classpath 有没有某类、容器有没有某 Bean、配置属性是否匹配）。starter 本质是「依赖聚合 + 一个自动配置模块」：业务引 starter 即得到默认 Bean；配置属性经 @EnableConfigurationProperties 绑定 application.yml。自定义覆盖：容器里自己定义同类型 Bean 后，@ConditionalOnMissingBean 的自动配置自动让位，这就是「约定可覆盖」的实现点。',
  cs:'给公司组件库做 starter：业务方只需引依赖加一个 yml 配置段即可接入统一审计日志；通过 @ConditionalOnProperty 提供开关，接入成本从半天降到十分钟。',
  code:'```java\n@AutoConfiguration\n@ConditionalOnClass(RedisTemplate.class)\n@EnableConfigurationProperties(CacheProps.class)\npublic class AuditAutoConfiguration {\n\n    @Bean\n    @ConditionalOnMissingBean            // 用户自定义了同类型 Bean 时自动让位\n    public AuditLogger auditLogger(CacheProps props) {\n        return new FileAuditLogger(props.getDir());\n    }\n}\n```',
  pit:'误区：说自动装配靠扫描包名（那是 @ComponentScan）；把 starter 和自动配置混为一谈（starter 是依赖聚合）；自定义 Bean 不生效时想不到 @ConditionalOnMissingBean 的让位规则。',
  fu:[ { q:'怎么排查一个 Bean 没被装配？', h:'--debug 启动看条件评估报告（ConditionEvaluationReport），正负匹配一目了然。' },
      { q:'自动配置类加载顺序怎么控制？', h:'@AutoConfigureBefore/After 与排序注解，imports 文件顺序为次序兜底。' } ],
  ver:'Boot 2.7 起spring.factories 的自动配置条目迁移到 AutoConfiguration.imports 文件；Boot 3 彻底移除旧入口；Jakarta 命名空间切换。',
  rel:['bean-lifecycle','ioc-aop'] },

{ id:'j-g1', pos:'java', cat:'jvm', kn:'gc-collectors', d:3, f:2,
  title:'G1 收集器的混合回收是怎么触发的？',
  tags:['G1','GC'], ent:[], views:980, st:'review', dt:'12-26',
  quick:'G1 把堆划成等大 Region，年轻代回收（YoungGC）后持续追踪各 Region 垃圾比例；当老年代占用达到 InitiatingHeapOccupancyPercent（默认 45%）触发并发标记周期，标记完成后进入混合回收（MixedGC），每次把部分高垃圾占比的老年代 Region 与年轻代一起回收，直到达标或转 FullGC 兜底。',
  deep:'触发链：① IHOP 阈值（InitiatingHeapOccupancyPercent，默认 45%，可被自适应调整）到达 → 启动并发标记：initial mark（搭车一次 YoungGC）→ concurrent marking（与应用并发，SATB 快照）→ remark（STW 短停）→ cleanup；② 标记完成后进入混合回收阶段：G1 按每个 Region 的「垃圾占比+存活对象回收价值」排序（这就是 Garbage First 名字的由来），每轮 MixedGC 选择一定数量老年代 Region 加入回收集合，配合 -XX:G1MixedGCCountTarget 控制轮数、G1HeapWastePercent 设定「剩余垃圾低于阈值就停」；③ 若并发标记期间分配速度过快耗尽空间（to-space exhausted / humongous 分配失败），会退化为 FullGC（单线程串行，长 STW，是重点调优告警信号）。大对象：超过 Region 一半的对象直接进 humongous 区，是触发提前并发标记的常见元凶。',
  cs:'压测出现周期性 2 秒停顿，日志定位 to-space exhausted：大批 byte[] 缓冲对象直接晋升 humongous 区；调大 G1HeapRegionSize（32m）并把缓冲池化后 FullGC 消失。',
  code:'```bash\n# G1 关键参数（JDK 11+ 默认收集器）\n-XX:+UseG1GC\n-XX:MaxGCPauseMillis=200              # 目标停顿，不是承诺\n-XX:InitiatingHeapOccupancyPercent=45 # 并发标记启动阈值\n-XX:G1HeapRegionSize=32m              # 大对象多时调大 Region\n-XX:G1HeapWastePercent=10             # 剩余垃圾低于此比例停止 Mixed\n```',
  pit:'误区：把 MaxGCPauseMillis 设得过小导致频繁 GC；认为 IHOP 触发的是 MixedGC 本身（触发的是并发标记，标记完才有 Mixed）；忽略 humongous 大对象对 G1 的杀伤力。',
  fu:[ { q:'G1 和 CMS 的本质区别？', h:'CMS 是分代+并发标记老年代，有碎片；G1 是 Region 化、可预测停顿、整体标记整理局部复制。' },
      { q:'to-space exhausted 是什么？', h:'晋升时 Survivor/Old 副区域耗尽，并发标记失败退化 FullGC，需扩堆或调 Region。' } ],
  ver:'JDK 9 起 G1 为默认收集器；JDK 10 并行化 FullGC；JDK 12 可中止回收集合（abortable mixed）；CMS 在 JDK 14 被移除。',
  rel:['memory-areas','tuning-troubleshooting'] },

{ id:'j-mem', pos:'java', cat:'jvm', kn:'memory-areas', d:2, f:1,
  title:'JVM 运行时内存区域有哪些？各自的用途？',
  tags:['内存区域'], ent:['腾讯'], views:2010, st:'learn', dt:'12-20',
  quick:'线程私有：程序计数器、虚拟机栈（局部变量表/栈帧）、本地方法栈；线程共享：堆（对象实例，分代布局）、方法区（8+ 由元空间实现，存类元信息）；之外还有直接内存（NIO Buffer）。',
  deep:'程序计数器：当前线程字节码行号，唯一无 OOM 区域。虚拟机栈：每个方法一个栈帧（局部变量表、操作数栈、动态链接、返回地址），递归过深 StackOverflowError，栈扩展失败 OutOfMemoryError；-Xss 控制大小。本地方法栈服务 native 方法。堆：对象主战场，-Xms/-Xmx，G1 前按新生代（Eden+两 Survivor）/老年代分代，G1 后逻辑分代物理 Region 化；GC 主战场。方法区：存类元数据、运行时常量池、静态变量；JDK 8 起永久代移除，改为元空间 Metaspace 使用本地内存，-XX:MaxMetaspaceSize 防类加载器泄漏打爆物理内存。直接内存：NIO 的 DirectByteBuffer，受 -XX:MaxDirectMemorySize 约束，不在堆内但可被 OOM。常见异常映射：堆 OOM → 大对象/泄漏；Metaspace OOM → 动态类生成（cglib/反射）泄漏；栈 SOF → 无终止递归。',
  cs:'压测中 Metaspace 持续增长不回落，排查是反射类缓存未清（groovy 脚本引擎）；给脚本类加载器独立隔离并限制上限后稳定。',
  code:'```bash\n# 与内存区域对应的关键参数\n-Xms2g -Xmx2g            # 堆\n-Xss512k                 # 线程栈\n-XX:MaxMetaspaceSize=256m # 元空间（类元数据，本地内存）\n-XX:MaxDirectMemorySize=512m # 直接内存（NIO）\n```',
  pit:'误区：说「JDK 8 方法区没了」（实现从永久代换为元空间）；把直接内存算进堆；认为静态变量在栈上（在堆，JDK 8+ 落 Class 对象/元空间关联）。',
  fu:[ { q:'String 常量池在哪里？', h:'运行时常量池的字符串部分，JDK 7 起从永久代移到堆。' },
      { q:'栈上分配存在吗？', h:'逃逸分析后标量替换/栈上分配是 JIT 优化，HotSpot 实际以标量替换为主。' } ],
  ver:'JDK 8 移除永久代改元空间；JDK 9 弃用 finalize、JDK 18（JEP 421）标记为弃用待移除（Deprecate for Removal），资源清理改用 try-with-resources / Cleaner；ZGC/Shenandoah 改变堆布局认知但区域语义仍在。',
  rel:['gc-collectors','class-loading'] },

{ id:'j-oom', pos:'java', cat:'jvm', kn:'tuning-troubleshooting', d:3, f:2,
  title:'线上 OOM 问题的一般排查思路是什么？',
  tags:['OOM','排查'], ent:['阿里巴巴'], views:610, st:'new', dt:'12-18',
  quick:'先保现场：堆转储（-XX:+HeapDumpOnOutOfMemoryError 或 jmap -dump）；再分析：MAT/JProfiler 看支配树定位最大对象与 GC Root 引用链；结合 gc.log 判断是内存泄漏（老年代持续上涨不回落）还是内存溢出（瞬时大对象）；最后对症改代码或调参。',
  deep:'分型排查：① java heap space：dump 分析直方图——大数组/缓存无界（HashMap 当缓存不淘汰）/连接未关；看引用链到 GC Root 判定是否泄漏。② GC overhead limit exceeded：老年代几乎满且 GC 空转，同堆泄漏处理。③ Metaspace：动态生成类（cglib/反射/groovy）泄漏，jstat -gcmetacapacity 或 dump 看类加载器数量。④ 直接内存：NIO 大 buffer，Netty 池化统计 + MaxDirectMemorySize。⑤ unable to create native thread：线程数超限（ulimit/线程池滥用），jstack 数线程。⑥ swap/容器 CGroup 限制被 JVM 当成物理内存导致误判——容器里必须显式 -Xmx。临时止血：重启前一定留 dump 与 gc.log；长期治理：无界集合改有界（Caffeine 带 weight/maximum）、批处理分页、容量回归压测。',
  cs:'一次生产 OOM：dump 显示 8 万个 OrderTask 对象被静态 Map 强引用，任务完成后从未清理；改为带过期与上限的本地缓存后两年未复发。',
  code:'```bash\n# 现场三板斧\njmap -dump:live,format=b,file=heap.hprof <pid>          # 堆转储\njstat -gcutil <pid> 1000 10                             # 各代占用趋势\njstack <pid> > stack.txt                                # 线程栈（线程 OOM 用）\n# 启动参数兜底：OOM 自动留档\n-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/data/dump/\n```',
  pit:'误区：dump 前先重启（现场全丢）；用 jmap -dump:live 触发 full GC 影响线上（大堆服务慎用，优先 HeapDumpOnOutOfMemoryError）；把容器内存限制与 JVM 参数脱钩。',
  fu:[ { q:'MAT 里 Dominator Tree 看什么？', h:'对象保留内存占比与引用链，直接定位「谁占着不放」。' },
      { q:'Leak Suspects 可靠吗？', h:'启发式报告只能当线索，结论必须回到代码验证。' } ],
  ver:'JDK 9+ 统一 JVM 日志 -Xlog:gc*：替代旧 -XX:+PrintGCDetails；JFR（JDK 11 免费）可低开销录制内存分配事件。',
  rel:['memory-areas','gc-collectors'] },

{ id:'j-mq', pos:'java', cat:'mq', kn:'reliable-delivery', d:2, f:2,
  title:'如何保证消息队列的消息不丢失？',
  tags:['可靠投递'], ent:['美团'], views:930, st:'new', dt:'12-19',
  quick:'三段都不可丢：生产端——发送确认（confirm/acks=all）+ 失败重投 + 本地消息表兜底；Broker——持久化开关与刷盘策略、多副本；消费端——关自动 ACK，业务处理成功后手动确认，失败重试进死信队列人工干预。',
  deep:'生产端：普通发送可能网络闪断丢失；异步 confirm / RocketMQ 同步发送 + SendResult 回执，失败进入重试；更保险是本地消息表：业务与消息记录同事务落库，定时任务扫未确认记录补偿投递，做到「至少一次」。Broker：Kafka 设 replication.factor>=3、min.insync.replicas>=2、acks=all，unclean.leader.election=false；RocketMQ 刷盘 SYNC_FLUSH（金融级）或异步刷盘+主从同步；RabbitMQ 队列与消息都 durable，镜像/仲裁队列。消费端：autoCommit/autoAck 关闭，处理完再手动 ack；注意「处理成功但 ack 前宕机」导致重复投递——所以消费必须幂等（唯一键/去重表/版本号）。监控：堆积告警、发送成功率、死信队列巡检。',
  cs:'订单超时关闭消息曾因消费者自动 ack 后处理崩溃而丢失；改手动 ack + 业务幂等表，配合死信队列告警，一个月内零丢单。',
  code:'```java\n/* 消费幂等：唯一业务键去重 */\n@RocketMQMessageListener(topic = "order-close", consumerGroup = "order-close-cg")\npublic class OrderCloseConsumer implements RocketMQListener<MessageExt> {\n    public void onMessage(MessageExt msg) {\n        String bizId = msg.getKeys();\n        if (!dedupTable.tryInsert(bizId)) { return; }   // 已消费直接跳过\n        try { closeOrder(bizId); }\n        catch (Exception e) { dedupTable.remove(bizId); throw e; } // 失败回滚去重标记重试\n    }\n}\n```',
  pit:'误区：以为开了持久化就不丢（刷盘策略 async 仍可能丢尾）；消费端自动 ack；重试风暴（退避策略缺失）；只保证「不丢」忽略「不重」导致脏数据。',
  fu:[ { q:'至少一次 vs 至多一次怎么取舍？', h:'金融/订单类选至少一次+幂等；日志埋点类可容忍丢失选至多一次换吞吐。' },
      { q:'本地消息表的代价？', h:'同事务多一次写与扫描任务，但换来可靠投递，通常值得。' } ],
  ver:'Kafka 3.x 默认 acks=all 配合幂等生产者 enable.idempotence=true；RocketMQ 5 主打 Native 存储与代理模式；RabbitMQ 3.12 队列类型以 Quorum 为主推。',
  rel:['order-dedup','mq-basics'] },

{ id:'j-seckill', pos:'java', cat:'design', kn:'scenario-design', d:3, f:1,
  title:'设计一个秒杀系统，你会怎么考虑？',
  tags:['秒杀','高并发'], ent:['阿里巴巴','字节跳动'], views:1450, st:'new', dt:'12-17',
  quick:'核心是「层层削峰 + 最终一致」：前端静态化与按钮防抖限流 → 网关令牌/限流 → Redis 预扣库存（Lua 原子）→ MQ 异步下单 → DB 最终扣减与幂等兜底；库存不足快速失败，热点数据隔离独立部署。',
  deep:'分层拆解：① 流量层：活动页静态化 CDN、URL 加随机 token 防脚本、前端按钮置灰与验证码削峰；② 网关层：按 uid/ip 令牌桶限流、黑名单、答题防机器人；③ 服务层：库存提前加载进 Redis，下单走 Lua（判断+扣减原子）防超卖，成功者发 MQ 立即返回「排队中」；④ 异步下单：消费者落订单与数据库扣减（乐观锁 version 或 where stock>0 条件更新兜底），失败回滚 Redis 补偿；⑤ 一致性：超时未支付回补库存（延迟消息）；⑥ 兜底：全链路降级预案（直接返回售罄）、热点隔离（独立集群/单元化）、对账任务校准 Redis 与 DB 库存。防超卖的本质是把「读-判-写」收敛为原子上限操作，任何一层都不依赖「查了再改」。',
  cs:'大促秒杀第一版直接打到 DB 行锁，QPS 5000 就锁等待超时；改造为 Redis Lua 预扣 + MQ 异步落单后，DB 峰值写入降到两位数，零超卖。',
  code:'```lua\n-- Redis 预扣库存（原子：判断 + 扣减）\nlocal stock = tonumber(redis.call("GET", KEYS[1]) or "0")\nif stock <= 0 then return -1 end        -- 售罄快速失败\nredis.call("DECR", KEYS[1])\nreturn stock - 1                        -- 返回剩余，>0 即抢购成功\n```',
  pit:'误区：先 select 再 update 判库存（必须原子条件更新）；把限流只做在应用层（网关前置）；忽略超卖与少卖都要对账；返回「排队中」却没做状态查询接口。',
  fu:[ { q:'Redis 和 DB 库存不一致怎么办？', h:'以 DB 为准做对账补偿，Redis 是「准予入场」的信号不是最终账本。' },
      { q:'令牌桶和漏桶选哪个？', h:'秒杀要突发放行一波再排队，令牌桶更贴合；匀速保护下游用漏桶。' } ],
  ver:'无强版本依赖：方案随 Sentinel（1.8 流控规则）、Redis 7 Lua/Function、MQ 事务消息能力演进。',
  rel:['gateway-ratelimit','reliable-delivery'] },

{ id:'j-string', pos:'java', cat:'java-basics', kn:'string', d:1, f:1,
  title:'Java 中 String 为什么设计成不可变的？',
  tags:['不可变'], ent:[], views:1890, st:'learn', dt:'12-15',
  quick:'安全性（字符串被广泛用作参数：文件路径、类名、网络地址、数据库连接串，可变会被篡改）、线程安全（不可变天然并发安全可共享）、哈希缓存（hashCode 只算一次，适合做 HashMap key）、字符串常量池复用的前提。',
  deep:'不可变的实现：final char[]（JDK 9 起改为 byte[] + coder 节省内存，Compact Strings）、类 final 防子类破坏、不暴露修改内部数组的方法、修改类操作（replace/concat）一律返回新对象。好处：① 安全——SecurityManager 时代的类加载/文件路径都是字符串，可变对象会成为攻击面；② hashCode 缓存成字段，首次计算后直接用，作为 key 高效且不因值变化导致「寻址失效」；③ 常量池 intern 让相同字面量共享一个对象，减少内存；④ 多线程共享无需同步。代价：大量拼接产生中间对象，需要 StringBuilder/StringBuffer（前者非线程安全更快，后者方法加锁）。JDK 9 Compact Strings 把纯拉丁字符按 byte 存，内存减半，是常见的版本追问加分点。',
  cs:'报表导出拼 SQL 用 String 循环 + ，大表导出时 GC 压力异常，换 StringBuilder 后内存占用降为原来的十分之一。',
  code:'```java\npublic class StrDemo {\n    public static void main(String[] args) {\n        String a = "lab";\n        String b = "lab";\n        System.out.println(a == b);            // true：常量池共享同一对象\n        String c = new String("lab");\n        System.out.println(a == c);            // false：堆中新对象\n        System.out.println(a == c.intern());   // true：intern 回池\n    }\n}\n```',
  pit:'误区：说「因为 final 所以不可变」（final 类防继承 ≠ 字段不可变，关键是不暴露修改路径）；循环里用 + 拼接（每次新建对象）；混淆 == 与 equals（常量池陷阱）。',
  fu:[ { q:'String、StringBuilder、StringBuffer 怎么选？', h:'不可变值用 String；单线程拼接 StringBuilder；多线程共享拼接 StringBuffer（已很少见）。' },
      { q:'JDK 9 的 Compact Strings 是什么？', h:'byte[] + coder 编码标记，Latin-1 字符串内存减半，API 无感。' } ],
  ver:'JDK 7 起常量池从永久代移到堆；JDK 9 Compact Strings（JEP 254）；JDK 9 弃用 finalize、JDK 18（JEP 421）标记为弃用待移除（Deprecate for Removal）。',
  rel:['data-types','oop'] },

{ id:'j-ratelimit', pos:'java', cat:'distributed', kn:'gateway-ratelimit', d:2, f:2,
  title:'常见限流算法有哪些？分别适用什么场景？',
  tags:['限流'], ent:['字节跳动'], views:850, st:'new', dt:'12-16',
  quick:'计数器固定窗口（简单但临界双倍突刺）、滑动窗口（精细统计消除突刺）、漏桶（恒定速率整流，保护下游）、令牌桶（允许突发、预放令牌，网关主流）；集群维度用 Redis+Lua 或 Sentinel 规则中心实现。',
  deep:'固定窗口：每分钟计数清零，实现最省，但窗口边界两侧各打满会瞬时双倍流量。滑动窗口：把窗口切成小格统计最近 N 秒，精度与格子数成正比，适合短窗口防刷。漏桶：请求进桶、固定速率流出，超量拒绝——把不均匀的上游整成匀速，保护脆弱下游（如老系统、三方接口）。令牌桶：恒速放令牌，桶容量即允许的突发上限——既能限平均速率又能容忍合理突发，网关与 Sentinel/Redis-Lua 限流的主流选择。集群限流：本地计数不共享会失真，用 Redis INCR+EXPIRE/Lua 原子判断（小并发够用，高并发网络开销大），或 Sentinel 集群流控由 token server 统一发令牌。维度上还有：用户级（防刷）、接口级（保护资源）、全局容量（保护依赖）、并发数限制（信号量/线程池隔离）。',
  cs:'开放接口被爬虫打爆，先上 Nginx 层 ip 令牌桶拦掉九成流量，业务层再按 uid 滑动窗口做精细防刷，下游服务 CPU 从 90% 降到 30%。',
  code:'```java\n/* 简易令牌桶（生产建议直接用 Resilience4j RateLimiter / Sentinel） */\npublic class TokenBucket {\n    private final int capacity;          // 桶容量 = 允许的最大突发\n    private final double refillPerSec;   // 令牌补充速率\n    private double tokens; private long last = System.nanoTime();\n\n    public TokenBucket(int capacity, double refillPerSec) {\n        this.capacity = capacity; this.refillPerSec = refillPerSec;\n        this.tokens = capacity;\n    }\n    public synchronized boolean tryAcquire() {\n        long now = System.nanoTime();\n        tokens = Math.min(capacity, tokens + (now - last) / 1e9 * refillPerSec);\n        last = now;\n        if (tokens >= 1) { tokens -= 1; return true; }\n        return false;                    // 被限流：快速失败 + Retry-After\n    }\n}\n```',
  pit:'误区：固定窗口当精确限流（临界突刺）；限流阈值拍脑袋（要压测定容量）；被限流时不返回 Retry-After（客户端只会重试得更凶）。',
  fu:[ { q:'限流、熔断、降级的区别？', h:'限流拒超额流量在入口，熔断依错误率断开依赖防雪崩，降级是主动关闭非核心功能保主链路。' },
      { q:'单机阈值怎么折算集群？', h:'按实例数均摊有失真，网关层统一限流或 Sentinel 集群流控更准。' } ],
  ver:'Sentinel 1.8 支持集群流控与热点参数限流；Spring Cloud Gateway 4 内置 RequestRateLimiter（Redis Lua 令牌桶）。',
  rel:['distributed-theory','scenario-design'] }
];

/* ---------- 前端 12 题（含 2 道标杆样题全文） ---------- */
QS.push(
{ id:'f-reactivity', pos:'frontend', cat:'vue3', kn:'reactivity', d:2, f:1,
  title:'Vue 3 的响应式系统是怎么实现的？和 Vue 2 的 Object.defineProperty 相比有什么区别？',
  tags:['Proxy','响应式'], ent:['字节跳动','阿里巴巴'], views:2760, st:'learn', dt:'12-25',
  quick:'Vue 3 用 Proxy 代理整个对象，在 get 里收集依赖、set 里触发更新，天然支持新增/删除属性、数组索引和 length，还有 Map/Set；Vue 2 靠 defineProperty 递归劫持已有属性，需要 $set、数组方法重写等补丁，且初始化时全量递归，大对象开销大。',
  deep:'Vue 3 响应式核心是 reactive() 基于 Proxy 的 track/trigger 机制：读取属性时 track 把当前生效的 effect（组件渲染或 computed）登记进 targetMap（按对象→属性组织的依赖桶），写入时 trigger 取出依赖执行。ref 用于原始值包装，访问 .value 时完成依赖收集。与 Vue 2 的差异：① 拦截能力——defineProperty 无法感知属性新增/删除与数组直接索引赋值，Vue 2 被迫提供 $set/$delete 并重写七个数组方法（push/pop/shift/unshift/splice/sort/reverse）；Proxy 的 trap 机制覆盖属性增删、数组索引与 length 等全部拦截场景（Vue 3 按需使用其中若干）；② 时机——Vue 2 初始化递归劫持整棵数据树，Vue 3 Proxy 是惰性代理，访问到才转换深层对象，初始化更快；③ 原生支持 Map/Set；④ effect 调度与依赖清理更精确，配合组件级更新减少无谓渲染。边界：解构 reactive 对象会失去响应性（需 toRefs）；Proxy 无法代理原始值，故有 ref；Vue 2 的「运行期新增属性视图不更新」问题在 Vue 3 中天然不存在。',
  cs:'迁移一个 Vue 2 列表页到 Vue 3 时，原先大量 $set 都可以删掉，直接对数组元素整体赋值即触发更新，代码可读性明显提升。',
  code:'```js\nimport { reactive, watchEffect } from \'vue\'\nconst state = reactive({ list: [] })\nstate.list[0] = { id: 1 }        // Vue 3 直接生效；Vue 2 需 $set\nstate.list.length = 0            // 同样可被侦测\nstate.extra = \'new\'              // 新增属性无需 $set\nwatchEffect(() => console.log(state.extra))\n```',
  pit:'误区：认为 Proxy 有性能陷阱所以 Vue 3 更慢（惰性代理通常更快）；reactive 解构后仍保持响应（实际会断开，需 toRefs）；混淆 ref 与 shallowRef 的深层追踪行为。',
  fu:[ { q:'ref 和 reactive 怎么选？', h:'单值/需要整体替换用 ref，对象聚合状态用 reactive；组合式函数返回用 toRefs 解构。' },
      { q:'watch 和 watchEffect 的区别？', h:'watch 显式指定依赖可拿到旧值；watchEffect 自动收集依赖，立即执行一次。' } ],
  ver:'Vue 2：defineProperty + $set + 数组方法重写；Vue 3（3.0+）：Proxy + track/trigger；Vue 3.4 重构了响应式系统（更高效的依赖触发与 computed 实现），3.5 引入 onWatcherCleanup 等细节 API。',
  rel:['composition-api','component-communicate'] },

{ id:'f-eventloop', pos:'frontend', cat:'js-core', kn:'event-loop', d:2, f:1,
  title:'说说浏览器的事件循环机制，宏任务和微任务的区别是什么？',
  tags:['事件循环','微任务'], ent:['字节跳动'], views:3080, st:'review', dt:'12-24',
  quick:'JS 单线程，事件循环每轮：取出一个宏任务（setTimeout、I/O、事件回调等）执行 → 清空整个微任务队列（Promise.then、queueMicrotask、MutationObserver）→ 必要时执行渲染。微任务优先级更高，在同一轮全部清空后才可能发生 UI 更新。',
  deep:'执行模型：调用栈执行同步代码；异步回调按类型入队。宏任务队列每轮只取一个，微任务队列每轮必须清空，因此 Promise.then 的回调总在下一个宏任务之前执行。渲染时机位于微任务清空之后、下一个宏任务之前，浏览器按帧调度（requestAnimationFrame 在渲染前调用），所以连续的微任务会阻塞绘制——无限递归的 Promise 链会让页面卡死而 setTimeout 链不会。常见时序题套路：同步代码 → 微任务（按入队先后执行，Promise.then、queueMicrotask 与 MutationObserver 共用同一条微任务队列，无类型间优先级）→ 宏任务（setTimeout/setInterval、I/O、UI 事件；setImmediate 仅 Node）。async/await 是语法糖：await 之后的代码等价于 promise.then。Vue 的 nextTick 优先微任务，这就是「改数据后 nextTick 里能拿到更新后 DOM」的原理。Node 环境差异：Node 11+ 与浏览器趋同（每个宏任务后清微任务），此前是阶段间清空；process.nextTick 优先级高于 Promise 微任务。',
  cs:'排查过一个「动画卡顿」问题：滚动监听里用 Promise 链做无限节流，微任务连续执行挤掉了渲染帧，改成 requestAnimationFrame 后恢复 60fps。',
  code:'```js\nconsole.log(\'1\')\nsetTimeout(() => console.log(\'2\'))          // 宏任务\nPromise.resolve().then(() => console.log(\'3\')) // 微任务\nqueueMicrotask(() => console.log(\'4\'))        // 微任务\nconsole.log(\'5\')\n// 输出：1 5 3 4 2\n```',
  pit:'误区：认为 setTimeout(fn,0) 先于 Promise.then（相反）；把渲染算作微任务（渲染是独立阶段，且每轮循环未必渲染）；忽略 MutationObserver 属微任务；把 Node 主模块里 setImmediate 与 setTimeout(0) 的先后当成确定值（实际不确定，仅在 I/O 回调内 setImmediate 恒先）。',
  fu:[ { q:'为什么 nextTick 能在 DOM 更新后执行？', h:'Vue 把更新刷新函数放进微任务队列，nextTick 回调排在其后。' },
      { q:'Node 里 setImmediate 和 setTimeout(0) 谁先执行？', h:'没有确定答案：主模块（非 I/O 回调）里二者顺序不确定，受进程启动到进入事件循环的耗时影响；只有在 I/O 回调内调用时 setImmediate 才恒先于 setTimeout(0)。' } ],
  ver:'HTML 规范把任务分为 task 与 microtask（早年的「宏任务」是习惯叫法）；Node 11 起微任务时机与浏览器一致，Node 15 起 unhandled rejection 直接导致进程退出。',
  rel:['es6-features','browser-render'] },

{ id:'f-flex', pos:'frontend', cat:'html-css', kn:'flex-grid', d:1, f:2,
  title:'Flex 和 Grid 布局怎么选？分别说说典型用法。',
  tags:['布局'], ent:[], views:560, st:'new', dt:'12-14',
  quick:'Flex 是一维布局（行或列），适合组件内部排列与不定宽内容分布；Grid 是二维布局（行×列同时定义），适合整页骨架与卡片矩阵。两者不冲突：页面级用 Grid，组件级用 Flex。',
  deep:'Flex 主轴/交叉轴模型：justify-content 控主轴、align-items 控交叉轴，flex:1 的本质是 flex-grow:1 + flex-basis:0，等分剩余空间；经典场景：导航项排布、卡片 footer 底部对齐（margin-top:auto）、表单 label 与控件对齐。Grid 显式行列：grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)) 一行代码实现响应式卡片墙，无需媒体查询；gap 控制行列间距；子项可用 grid-area 放置任意区域，适合后台布局（侧栏+头部+内容+底栏）。坑：flex 里的 min-width:auto 会让长文本撑破容器（子项加 min-width:0）；Grid 的隐式行高不一致时用 grid-auto-rows 统一。',
  cs:'后台首页从 float 时代迁移到 Grid 骨架 + Flex 组件内布局后，响应式适配的 CSS 行数减少约七成，删掉了几乎所有媒体查询 hack。',
  code:'```css\n/* 页面骨架：Grid 二维 */\n.layout { display: grid; grid-template-columns: 220px 1fr;\n  grid-template-rows: 56px 1fr; grid-template-areas: "side head" "side main"; }\n/* 卡片墙：Grid 自适应列 */\n.cards { display: grid; gap: 16px;\n  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); }\n/* 组件内：Flex 一维 */\n.toolbar { display: flex; justify-content: space-between; align-items: center; }\n```',
  pit:'误区：Grid 与 Flex 二选一（组合使用才是常态）；flex 子项不写 min-width:0 导致 truncate 失效；Grid 忘设 gap 又用 margin 模拟间距。',
  fu:[ { q:'sticky 定位的原理？', h:'相对正常流定位、滚动到阈值后「贴住」，父容器是其活动范围。' },
      { q:'1fr 和 auto 的区别？', h:'fr 是剩余空间分配，auto 是内容尺寸；混用时 auto 先分走内容宽。' } ],
  ver:'Flexbox 与 Grid 均为稳定特性；近年新增：subgrid（主流浏览器已支持）、aspect-ratio、gap 用于 Flex（Chrome 84+）。',
  rel:['box-model-bfc','responsive'] },

{ id:'f-bfc', pos:'frontend', cat:'html-css', kn:'box-model-bfc', d:2, f:1,
  title:'什么是 BFC？哪些场景会触发？',
  tags:['BFC'], ent:['美团'], views:720, st:'new', dt:'12-13',
  quick:'BFC（块级格式化上下文）是一块独立渲染区域，内部布局不影响外部。触发：根元素、float 非 none、绝对/固定定位、display:inline-block / flow-root / flex / grid、overflow 非 visible。作用：清除浮动、隔离 margin 合并、阻止文字环绕。',
  deep:'BFC 规则：内部的 Box 垂直排列；同一个 BFC 内相邻块级元素的 margin 会合并（两个不同 BFC 之间不会）；BFC 区域不与浮动元素重叠；计算 BFC 高度时浮动子元素也参与——这就是「overflow:hidden 清浮动」的原理，但会裁剪溢出内容，更语义化的是 display:flow-root（无副作用，专为创建 BFC 而来）。经典应用：① 两栏自适应：侧栏浮动 + 主栏 overflow:hidden（触发 BFC 不与浮动重叠）；② 父元素高度塌陷；③ margin 塌陷：父子 margin 合并，父加 BFC 隔离。先问盒模型再答 BFC 是好习惯：box-sizing:border-box 让 width 含 padding/border，是解决「宽度爆炸」的第一步。',
  cs:'营销页图片环绕文字需求，给文字块加 BFC 而不是手动算宽度，后期图片换成不同尺寸都无需改样式。',
  code:'```css\n/* 语义化创建 BFC：flow-root 无副作用 */\n.clearfix-flow { display: flow-root; }       /* 包住浮动子元素 */\n.aside { float: left; width: 200px; }\n.main { overflow: hidden; }                   /* BFC 不与浮动重叠 -> 两栏 */\n* { box-sizing: border-box; }                 /* 盒模型：width 含内边距边框 */\n```',
  pit:'误区：说「overflow:hidden 就是清浮动工具」（本质是创建 BFC，且裁剪溢出）；列举触发条件时漏 flow-root；忽略 margin 合并只发生在同一 BFC 相邻元素。',
  fu:[ { q:'margin 合并怎么防？', h:'父元素创建 BFC（flow-root）、中间加边框/内边距，或改为 flex 布局。' },
      { q:'BFC 与层叠上下文一回事吗？', h:'不是，BFC 管块级布局隔离，层叠上下文管 z-index 绘制顺序。' } ],
  ver:'display:flow-root 从 Chrome 58 起可用，是现代创建 BFC 的首选；legacy clearfix（::after zoom）只作旧浏览器兜底。',
  rel:['flex-grid','box-model-bfc'] },

{ id:'f-debounce', pos:'frontend', cat:'js-core', kn:'handwritten', d:2, f:1,
  title:'手写防抖和节流，并说明区别与使用场景。',
  tags:['防抖','节流'], ent:['阿里巴巴'], views:1340, st:'new', dt:'12-20',
  quick:'防抖：最后一次触发后 delay 才执行，期间再触发就重新计时——搜索框输入、窗口 resize；节流：固定周期内最多执行一次——滚动监听、按钮防重复点击。核心都是闭包保存定时器/时间戳。',
  deep:'防抖 debounce：每次触发 clearTimeout 重设，适合「等用户停下来再做」的事件（输入联想、表单校验、resize 结束后重算布局）；带 leading 选项可在首触发立即执行。节流 throttle：两种实现——时间戳版（立即执行，周期末不补）与定时器版（周期末补一次，首延后），合并版首尾都触发；适合「周期性必须执行」的场景（scroll 吸顶计算、mousemove 拖拽、防连点）。面试加分：① 用闭包保存状态；② 支持 cancel 与 immediate；③ 说明两者都解决了「高频事件拖垮渲染」，区别在执行时机。生产别重复造轮子：lodash _.debounce/_.throttle 覆盖边界选项。',
  cs:'搜索联想接口曾被打成雪崩（每键一字一请求），input 上加 300ms 防抖并配 AbortController 取消未完成请求后，QPS 降 95%。',
  code:'```js\nfunction debounce(fn, delay) {\n  let t = null\n  return function (...args) {\n    clearTimeout(t)\n    t = setTimeout(() => fn.apply(this, args), delay)\n  }\n}\nfunction throttle(fn, interval) {\n  let last = 0\n  return function (...args) {\n    const now = Date.now()\n    if (now - last >= interval) { last = now; fn.apply(this, args) }\n  }\n}\n// input.addEventListener(\'input\', debounce(search, 300))\n// window.addEventListener(\'scroll\', throttle(onScroll, 100))\n```',
  pit:'误区：防抖节流概念说反；箭头函数里用 arguments（改用 rest 参数）；忘了 this 传递（fn.apply(this)）；节流时间戳版首末行为说不清。',
  fu:[ { q:'requestAnimationFrame 能替代节流吗？', h:'视觉类场景可以（跟随帧率），但与业务限频语义不同，两者可组合。' },
      { q:'防抖的 cancel 有什么用？', h:'组件卸载时清理挂起定时器，防止已销毁组件被回调。' } ],
  ver:'无版本断言：lodash 4.x 与原生实现语义一致；AbortController 为现代取消请求标准。',
  rel:['es6-features','event-loop'] },

{ id:'f-closure', pos:'frontend', cat:'js-core', kn:'prototype-closure', d:2, f:1,
  title:'说说闭包的产生场景、作用与副作用。',
  tags:['闭包','作用域'], ent:['腾讯'], views:1580, st:'learn', dt:'12-18',
  quick:'函数与其词法作用域的引用组合就是闭包：内层函数访问外层变量，外层函数返回后变量仍存活。作用：封装私有状态、工厂函数、柯里化、回调携带上下文；副作用：被引用的变量无法回收，滥用易内存泄漏与意外共享。',
  deep:'词法作用域决定函数能访问定义时所在的作用域链；JS 函数是一等公民可被返回/传递，于是内层函数把外层变量「锁」在作用域链上，GC 不会回收仍被引用的对象。典型场景：模块模式（IIFE 返回带私有变量的接口）、循环里的回调（var 时代经典坑：var i 共享，let 每轮新绑定）、once/memoize 等高阶函数、事件处理器捕获组件状态。副作用：长生命周期闭包持有大对象（如 DOM 节点）造成泄漏，调试看 Chrome Memory 的 Retainers；闭包变量是引用不是快照，异步回调里读到的是「最终值」，这是面试时序题的高频错因。V8 把被内层引用的变量放「Pre-tail 环境」实现闭包，与「所有变量堆分配」的说法不同，答出实现细节是加分项。',
  cs:'组件卸载后轮询定时器仍在跑并闭包引用旧 state，引发更新警告与内存上涨；unmount 时 clearInterval 并置空引用后解决。',
  code:'```js\nfunction createCounter() {\n  let count = 0                    // 被内层引用 -> 闭包环境\n  return {\n    inc: () => ++count,\n    get: () => count\n  }\n}\nconst c = createCounter()\nc.inc(); console.log(c.get())      // 1：外部无法直接改 count，私有封装\n// 经典坑：var i 共享绑定\nfor (var i = 0; i < 3; i++) setTimeout(() => console.log(i))   // 3 3 3\nfor (let j = 0; j < 3; j++) setTimeout(() => console.log(j))   // 0 1 2\n```',
  pit:'误区：把「函数里定义函数」直接当闭包定义（关键是内部引用 + 存活）；认为闭包一定泄漏（只要及时解除引用就回收）；var 循环回调结果说错。',
  fu:[ { q:'闭包变量存在哪里？', h:'V8 中被捕获变量进入堆上的环境对象，不是简单复制进函数。' },
      { q:'怎么排查闭包内存泄漏？', h:'Memory 面板拍堆快照，看 Retainers 链找到闭包持有者。' } ],
  ver:'无版本断言：let/const 块级绑定（ES6）让循环闭包坑大幅减少；V8 实现细节随引擎演进。',
  rel:['types-scope','es6-features'] },

{ id:'f-async', pos:'frontend', cat:'js-core', kn:'es6-features', d:2, f:1,
  title:'async/await 的原理是什么？和 Promise 是什么关系？',
  tags:['Promise'], ent:[], views:990, st:'new', dt:'12-17',
  quick:'async/await 是 Promise + 生成器思想的语法糖：async 函数返回 Promise，await 把后续代码包装成 .then 回调并让出控制权，用同步写法编排异步；本质仍是微任务，错误用 try/catch 捕获。',
  deep:'async 函数体被引擎转成状态机（早期经 generator+co，现直接编译为 promise 链）：每个 await 是一次「暂停点」——把右侧值转成 Promise，注册 then 回调后返回，控制权交回事件循环；Promise resolve 后微任务里恢复执行并把结果交给表达式。因此：① await 后面的代码等价于 .then，在微任务里执行；② 多个 await 串行等待，若要并行必须先 Promise.all 或先创建再 await；③ 错误传播：await 一个 rejected promise 会抛出，try/catch 或 .catch 捕获，未捕获就是 unhandledrejection（Node 15 起直接退出进程）；④ async 返回值自动包 Promise，return 的非 Promise 值也会被 resolve。和 Promise 不是替代关系：Promise 是原语，async/await 是使用体验。并发编排仍靠 Promise.all/race/allSettled。',
  cs:'重构一段回调地狱的文件上传逻辑为 async/await 后，重试与超时控制代码行数减半；并发上传改 Promise.all 后总耗时从「求和」变「求最大」。',
  code:'```js\nasync function loadAll(ids) {\n  const tasks = ids.map(id => fetch(`/api/q/${id}`).then(r => r.json()))\n  const list = await Promise.all(tasks)   // 并行：先创建任务再统一 await\n  return list.filter(Boolean)\n}\nasync function main() {\n  try {\n    const data = await loadAll([1, 2, 3])\n    console.log(data.length)\n  } catch (e) {\n    console.error(\'失败:\', e.message)      // await 抛错可被 try/catch 捕获\n  }\n}\n```',
  pit:'误区：说 await 让 JS 「阻塞」主线程（是让出，不是阻塞）；循环里 for...await 本想并行（需要 map+Promise.all）；漏掉 try/catch 导致 unhandledrejection。',
  fu:[ { q:'Promise.all 与 allSettled 区别？', h:'all 短路失败；allSettled 收齐全部结果（fulfilled/rejected），适合批量容错。' },
      { q:'await 在普通函数里能用吗？', h:'不能，只能出现在 async 函数或顶层 await（ES 模块）中。' } ],
  ver:'async/await ES2017 落地；顶层 await ES2022（仅模块）；Promise.any ES2021。',
  rel:['event-loop','prototype-closure'] },

{ id:'f-tsgen', pos:'frontend', cat:'typescript', kn:'ts-generics-tools', d:3, f:2,
  title:'TypeScript 泛型在工具类型里是怎么用的？举几个例子。',
  tags:['泛型'], ent:['字节跳动'], views:430, st:'new', dt:'12-12',
  quick:'泛型是「类型的参数化」：Partial<T> 把属性全变可选、Pick/Omit 挑选/剔除字段、ReturnType 取函数返回值、Record<K,V> 构造键值映射。它们全靠映射类型 + keyof/typeof/infer 组合实现，我也可以手写同款。',
  deep:'实现机制三板斧：① 映射类型 { [K in keyof T]?: T[K] } 遍历键并改造值类型，加 ? 即 Partial，加 readonly 即 Readonly，加 -? 移除可选；② 条件类型 T extends U ? X : Y 配合 infer 从结构中「提取」类型：Parameters/ReturnType 用 infer R extends (()=>infer R)；③ never 的过滤特性：分布式条件类型里 never 被丢弃，Omit 借助 Exclude 剔除键。手写示例：DeepPartial 递归可选、GetByPath 用模板字面量类型做安全取值。约束：T extends object 保证操作合法；默认参数 T = unknown 提升易用性。工程价值：接口派生（从 API 返回类型 Pick 出表单类型）避免手写两份类型漂移。',
  cs:'前端表单类型从接口响应类型 Pick 派生后，后端字段变更在编译期直接报错，联调期类型不一致 bug 归零。',
  code:'```ts\ntype MyPartial<T> = { [K in keyof T]?: T[K] }              // 映射类型\ntype MyPick<T, K extends keyof T> = { [K2 in K]: T[K2] }   // 键约束 + 重新映射\ntype MyReturnType<T> = T extends (...args: any[]) => infer R ? R : never\n\ninterface Q { id: number; title: string; deep?: string }\ntype FormQ = MyPick<Q, \'title\' | \'deep\'>                   // { title: string; deep?: string }\ntype R = MyReturnType<() => Promise<Q>>                     // Promise<Q>\n```',
  pit:'误区：把 any 当万能解（丢掉检查）；Omit 与 keyof 联合类型在分布条件下的行为说不清；infer 放在返回值/参数位置的区别模糊。',
  fu:[ { q:'什么是分布式条件类型？', h:'裸类型参数上的条件类型会逐成员分发（联合类型自动拆分），加 [] 包住可阻止。' },
      { q:'泛型在运行时存在吗？', h:'不存在，类型擦除后是纯 JS，泛型只参与编译期检查。' } ],
  ver:'TS 4.x 引入模板字面量类型与键重映射（as 子句）；TS 5.x 装饰器标准化、satisfies 操作符。',
  rel:['ts-type-system','ts-engineering'] },

{ id:'f-comm', pos:'frontend', cat:'vue3', kn:'component-communicate', d:2, f:1,
  title:'Vue 3 组件间通信有哪些方式？',
  tags:['组件通信'], ent:['美团'], views:870, st:'new', dt:'12-16',
  quick:'父子：props 向下 + emit 向上；v-model 双向绑定（3.0 支持多个）；祖孙：provide/inject；任意层级：Pinia 状态库、事件总线（mitt，慎用）；模板引用 ref 拿子实例；插槽传递内容与作用域数据。',
  deep:'选型逻辑按「距离与复杂度」：① 父子直连 props/emit 最直观，props 只读单向数据流，emit 带载荷；② v-model:modelValue 在 3.0 起支持多个（v-model:title），表单组件标配；③ provide/inject 跨层注入，适合主题、字典、当前用户等「环境数据」，配合 Symbol key 防撞名，注意 provide 的值若为对象建议 readonly 防子级乱改；④ 跨组件共享业务状态用 Pinia（3.x 推荐替代 Vuex）：store 是响应式单例，devtools 可追踪；⑤ 兄弟/无关联组件尽量别用事件总线（mitt），可调试性差，除非一次性全局事件（如登出）；⑥ ref + defineExpose 调子组件方法（3.0 需显式暴露）；⑦ 作用域插槽让子组件把数据「回传」给父模板，是内容分发的正确姿势。反模式：深层 props 透传超过两层就该改 provide 或 store。',
  cs:'主题切换最初用事件总线广播，深链组件收不到且难排查；迁移 provide(inject) readonly + Pinia 后，任意层级即时生效，devtools 时间线可查。',
  code:'```vue\n<!-- 子组件 Child.vue -->\n<script setup>\ndefineProps({ title: String })\ndefineEmits([\'save\'])\ndefineExpose({ focus: () => {} })   // 供父组件 ref 调用\n</script>\n<!-- 父组件 -->\n<script setup>\nimport { provide, ref } from \'vue\'\nprovide(\'theme\', ref(\'dark\'))      // 跨层注入响应式值\n</script>\n```',
  pit:'误区：props 里直接改对象属性（破坏单向流，应 emit 或拆 store）；provide 传大对象不 readonly；滥用事件总线替代状态管理。',
  fu:[ { q:'v-model 在 Vue 3 的参数名？', h:'默认 modelValue/update:modelValue，可 v-model:title 自定义参数。' },
      { q:'Pinia 和 Vuex 差异？', h:'无 mutation、天然 TS 支持、支持多 store 组合式定义，3.x 官方主推。' } ],
  ver:'Vue 3.4 重构 defineModel 宏（组件内直接声明双向绑定）；Pinia 2.x 为官方推荐；Vuex 进入维护态。',
  rel:['composition-api','reactivity'] },

{ id:'f-httpcache', pos:'frontend', cat:'browser-network', kn:'http-https', d:2, f:1,
  title:'强缓存与协商缓存的区别？浏览器缓存策略是怎样的？',
  tags:['HTTP 缓存'], ent:['阿里巴巴'], views:1120, st:'new', dt:'12-15',
  quick:'强缓存：Cache-Control: max-age 内浏览器直接用本地副本，不发请求（200 from disk/memory cache）；协商缓存：过期后带 If-None-Match(ETag)/If-Modified-Since 问服务器，未变回 304 继续用本地。顺序：先强缓存，过期再协商。',
  deep:'强缓存字段：Cache-Control 优先于 Expires（HTTP/1.1）；常用指令 max-age、no-cache（可缓存但每次协商）、no-store（完全不存）、public/private、s-maxage（共享缓存）。协商缓存两组：① ETag/If-None-Match——内容指纹（Inode/大小/时间哈希或显式版本），内容级精确；② Last-Modified/If-Modified-Since——秒级时间戳；ETag 优先（能解决 1 秒内多次修改与分布式时间不一致）。命中协商返回 304 无 body，流量省、仍有 RTT。策略落地：HTML 用 no-cache 保证入口新鲜；带 hash 的静态资源（app.a1b2.js）max-age=31536000 immutable 长缓存；接口响应视业务加 no-cache 或短 max-age。调试：DevTools Network 的 Size 列显示 from cache 与 304；注意 DNS 缓存与 Service Worker 是缓存链更上游。',
  cs:'上线后发现老用户拿不到新版本，原因是 HTML 也被 CDN 配了长缓存；改为 HTML no-cache + 资源 immutable 后发布即时生效。',
  code:'```text\n# Nginx 典型缓存策略\nlocation / {\n  add_header Cache-Control "no-cache";          # HTML：每次协商（ETag）\n}\nlocation /assets/ {\n  add_header Cache-Control "public, max-age=31536000, immutable";  # 带 hash 资源：一年强缓存\n}\n# 请求链：强缓存命中(不发请求) -> 过期 -> If-None-Match 协商 -> 304/200\n```',
  pit:'误区：no-cache 当「不缓存」（是强制协商）；Expires 优先级高于 Cache-Control（相反）；ETag Nginx 默认基于mtime+size，集群多机不一致时误 200。',
  fu:[ { q:'304 有成本吗？', h:'省了 body 但仍有请求往返，配合 immutable 让带 hash 资源连协商都免。' },
      { q:'Service Worker 缓存在哪一层？', h:'应用层可编程缓存，优先级高于 HTTP 缓存，可自选策略（stale-while-revalidate 等）。' } ],
  ver:'HTTP/1.1 定义 Cache-Control；ESI 与 CDN 的 stale-while-revalidate（Chrome 75+ 支持）属渐进增强；HTTP/3 对缓存语义无变化。',
  rel:['cache-storage','browser-render'] },

{ id:'f-xss', pos:'frontend', cat:'browser-network', kn:'frontend-security', d:2, f:2,
  title:'XSS 与 CSRF 的攻击原理和防御方案？',
  tags:['安全'], ent:[], views:680, st:'new', dt:'12-11',
  quick:'XSS：恶意脚本注入页面在受害者浏览器执行——防御：输入输出转义、CSP、HttpOnly Cookie、框架默认转义少用 v-html。CSRF：借用用户已登录 Cookie 伪造跨站请求——防御：CSRF Token、SameSite Cookie、校验 Origin/Referer。',
  deep:'XSS 三型：存储型（脏数据入库全员中招）、反射型（参数带脚本经服务端回显）、DOM 型（前端直接 innerHTML 拼接）。防御纵深：① 输出编码按上下文（HTML 实体/JS 字符串/URL/属性），入口过滤不可靠、出口转义才是根本；② 富文本走白名单净化（DOMPurify）；③ CSP 限制脚本源（default-src \'self\' + nonce）大幅缩小爆炸半径；④ Cookie 加 HttpOnly 使脚本读不到会话；⑤ 框架层默认转义，慎用 v-html/dangerouslySetInnerHTML。CSRF 原理：浏览器自动带 Cookie 的跨站表单/图片请求，服务端无法区分意图。防御：① SameSite=Lax/Strict（Cookie 跨站不携带，现代默认）；② CSRF Token：服务端下发随机 token，请求头携带并校验（双提交 Cookie 也可）；③ 校验 Origin/Referer 白名单；④ 敏感操作二次验证。注意 XSS 能偷 Cookie 绕过 CSRF 的部分防御，两者要一起治。',
  cs:'评论区曾出现存储型 XSS（前端 v-html 渲染用户输入），接入 DOMPurify 白名单 + CSP 上线后安全扫描清零。',
  code:'```js\n// 危险：直接渲染用户输入（存储型 XSS 温床）\nel.innerHTML = userComment\n// 安全：文本节点 / 框架插值默认转义\nel.textContent = userComment\n// 富文本白名单净化\nimport DOMPurify from \'dompurify\'\nel.innerHTML = DOMPurify.sanitize(userComment)\n// Cookie 双保险：HttpOnly + SameSite\n// Set-Cookie: sid=xxx; HttpOnly; Secure; SameSite=Lax\n```',
  pit:'误区：认为前端过滤输入就安全（出口转义才是主防线）；SameSite=None 没配 Secure 被拒；CSP 里留 unsafe-inline 等于没设；混淆 XSS（执行代码）与 CSRF（借身份发请求）。',
  fu:[ { q:'CSP nonce 怎么用？', h:'响应头带随机 nonce，页面内联脚本标 nonce 属性，动态内容注入也会被拦。' },
      { q:'JWT 放哪里不被 XSS 偷？', h:'放 HttpOnly Cookie（配合 CSRF 防御），避免 localStorage。' } ],
  ver:'SameSite 默认 Lax 自 Chrome 80 起逐步落地；CSP Level 3 支持 strict-dynamic；Trusted Types（Chrome）从根上禁 innerHTML 字符串。',
  rel:['http-https','browser-events'] },

{ id:'f-comp', pos:'frontend', cat:'vue3', kn:'composition-api', d:2, f:2,
  title:'为什么 Vue 3 推荐组合式 API？解决了什么问题？',
  tags:['组合式 API'], ent:['字节跳动'], views:540, st:'new', dt:'12-13',
  quick:'选项式按「选项类型」切代码，一个功能的 data/methods/watch 分散五处，复杂组件难维护且逻辑难复用；组合式按「功能」组织，相关代码聚在一起，配 setup 内的普通函数抽取，天然复用、TS 类型推导友好。',
  deep:'动机：① 大组件跳转成本——同一 feature 的响应式数据、方法、生命周期分散在 options 各段；② 复用机制弱——mixin 命名冲突、来源不明、隐式耦合；③ TS 支持差——this 上下文推导困难。组合式把组件逻辑写成函数：ref/reactive 声明状态、computed 派生、watch 副作用、onMounted 生命周期，全部可提取为 useXxx() 组合函数（如 useRequest/useTheme），显式 import 来源清晰、无命名冲突、参数返回值类型完备。与 React Hooks 差异：组合式 setup 只执行一次，无依赖数组、无闭包过期问题（Vue 响应式自动追踪）。落地建议：新组件优先组合式 + <script setup>；简单小组件用选项式也没问题，两者可共存；逻辑复用优先级：组合函数 > 无渲染组件 > mixin（不再推荐）。',
  cs:'列表页的「请求+分页+筛选」逻辑抽成 useListQuery 后，五个相似页面复用同一函数，需求变更只改一处，回归成本显著下降。',
  code:'```vue\n<script setup>\nimport { ref, computed, watch, onMounted } from \'vue\'\n\n// 功能内聚：筛选逻辑一处维护，可整段抽成 useFilter()\nconst kw = ref(\'\')\nconst list = ref([])\nconst filtered = computed(() => list.value.filter(i => i.title.includes(kw.value)))\nwatch(kw, v => console.log(\'搜索\', v))\nonMounted(async () => { list.value = await fetchList() })\n</script>\n```',
  pit:'误区：组合式=函数随便拆（要保持单一职责与返回响应式引用）；setup 返回普通值丢响应性（返回 ref 或 reactive）；把组合函数当 mixin 命名（use 前缀 + 明确入参出参）。',
  fu:[ { q:'<script setup> 的好处？', h:'更少样板、顶层绑定直接可用、编译期常量提升，组件运行更快。' },
      { q:'组合函数里能 await 吗？', h:'可以，配合 <Suspense> 处理异步组件树；否则在 onMounted/watchEffect 中调用。' } ],
  ver:'Vue 3.0 正式发布组合式 API；3.2 <script setup> 稳定；3.4 defineModel 等宏增强；2.7 向下移植了组合式 API（Transition 期过渡方案）。',
  rel:['reactivity','router-pinia'] }
);

/* ================= 模拟考试试卷 / 学习路线 / 专题题单 ================= */
var PAPERS = {
  ea: { id:'ea', name:'Java 综合摸底卷 A', min:45, tag:'官方 · 中等为主', ids:['j-hashmap','j-threadpool','j-btree','j-redis3p','j-bean','j-mysql-rr'] },
  eb: { id:'eb', name:'并发专项冲刺卷', min:30, tag:'高频优先 · 困难为主', ids:['j-synch','j-chm','j-volatile','j-g1'] },
  ec: { id:'ec', name:'前端精选摸底卷', min:45, tag:'前端 · 综合基础', ids:['f-reactivity','f-eventloop','f-bfc','f-debounce','f-httpcache','f-closure'] }
};
var ROUTES = {
  r1: { id:'r1', name:'Java 后端校招冲刺路线', lv:'冲刺', cls:'lv3', desc:'4 阶段 · 11 题 · 预计 21 天', stages:[
    { name:'阶段 1 · Java 基础与集合', ids:['j-string','j-hashmap'] },
    { name:'阶段 2 · 并发编程', ids:['j-synch','j-chm','j-threadpool'] },
    { name:'阶段 3 · JVM 与 MySQL', ids:['j-mem','j-g1','j-btree','j-mysql-rr'] },
    { name:'阶段 4 · Redis 与缓存', ids:['j-redis3p','j-redislock'] } ] },
  r2: { id:'r2', name:'并发专项突破', lv:'进阶', cls:'lv2', desc:'3 阶段 · 4 题 · 预计 10 天', stages:[
    { name:'阶段 1 · JMM 与可见性', ids:['j-volatile'] },
    { name:'阶段 2 · 锁与并发容器', ids:['j-synch','j-chm'] },
    { name:'阶段 3 · 线程池实战', ids:['j-threadpool'] } ] },
  r3: { id:'r3', name:'前端面试精选', lv:'入门', cls:'lv1', desc:'3 阶段 · 7 题 · 预计 8 天', stages:[
    { name:'阶段 1 · JS 核心', ids:['f-closure','f-eventloop','f-async'] },
    { name:'阶段 2 · Vue 3', ids:['f-reactivity','f-comm'] },
    { name:'阶段 3 · 浏览器与网络', ids:['f-httpcache','f-xss'] } ] }
};
var PLAYLISTS = {
  p1: { id:'p1', name:'字节高频 Java 6 题', kind:'企业高频', ids:['j-threadpool','j-chm','j-volatile','j-redislock','j-boot','j-ratelimit'] },
  p2: { id:'p2', name:'MySQL 索引与事务必刷 3 题', kind:'知识点专题', ids:['j-btree','j-mysql-rr','j-slowsql'] },
  p3: { id:'p3', name:'前端高频基础 5 题', kind:'知识点专题', ids:['f-eventloop','f-debounce','f-bfc','f-reactivity','f-httpcache'] },
  p4: { id:'p4', name:'场景设计专题 2 题', kind:'场景专题', ids:['j-seckill','j-ratelimit'] }
};
function qById(id) { for (var i = 0; i < QS.length; i++) { if (QS[i].id === id) { return QS[i]; } } return null; }

/* ================= 演示状态（localStorage 持久化，可重置） ================= */
var LS_KEY = 'lab-proto-state-v1';
function aiCfg() {
  try {
    var raw = localStorage.getItem('lab-ai-cfg');
    if (raw) { return JSON.parse(raw); }
  } catch (e) { /* ignore */ }
  return { qa: 20, iv: 3 };
}
function defaultState() {
  return {
    user: null,
    sto: {},
    favs: ['j-btree', 'j-redis3p', 'j-bean', 'f-eventloop'],
    wrong: [ { id:'j-volatile', times:2, at:'12-25' }, { id:'j-g1', times:1, at:'12-26' }, { id:'j-redislock', times:1, at:'12-24' } ],
    notes: { 'j-threadpool': { text:'面试记忆锚点：先数 7 参数 → 讲「先入队再扩容」反直觉点 → 收尾讲生产禁用 Executors。追问必背：allowCoreThreadTimeOut。', at:'12-26' } },
    routeProg: { r1:[true,true,false,false], r2:[true,true,false], r3:[false,false,false] },
    plProg: { p1:{ 'j-threadpool':true, 'j-chm':true }, p2:{ 'j-btree':true }, p3:{}, p4:{} },
    ai: { used:12 },
    iv: { used:0, hist:[ { pos:'java', date:'12-20', score:78 }, { pos:'frontend', date:'12-22', score:75 } ] },
    examHist: [ { paper:'Java 综合摸底卷 A', score:81.5, n:6, used:38, at:'12-24' }, { paper:'并发专项冲刺卷', score:67.5, n:4, used:29, at:'12-20' } ],
    sessions: null
  };
}
var S = defaultState();
(function loadState() {
  try {
    var raw = localStorage.getItem(LS_KEY);
    if (raw) {
      var saved = JSON.parse(raw);
      for (var k in saved) { if (Object.prototype.hasOwnProperty.call(saved, k)) { S[k] = saved[k]; } }
    }
  } catch (e) { /* 损坏则回默认 */ }
  /* 学习状态覆盖回放到题库数据 */
  for (var id in S.sto) { var q = qById(id); if (q) { q.st = S.sto[id]; } }
})();
function save() { try { localStorage.setItem(LS_KEY, JSON.stringify(S)); } catch (e) { /* ignore */ } }
function setStatus(q, st) { q.st = st; S.sto[q.id] = st; save(); }
function addWrong(q) {
  var hit = null;
  S.wrong.forEach(function (w) { if (w.id === q.id) { hit = w; } });
  if (hit) { hit.times++; hit.at = todayShort(); } else { S.wrong.push({ id:q.id, times:1, at:todayShort() }); }
  setStatus(q, 'review');
}
function todayShort() {
  var d = new Date();
  return pad2(d.getMonth() + 1) + '-' + pad2(d.getDate());
}

/* ================= AI 会话种子 ================= */
var AI_TEXT_CALLERRUNS = '这是一个好问题。CallerRunsPolicy 的风险在于它把执行压力转移给了提交线程：\n\n1. 如果提交方是 Tomcat 工作线程，任务会占用请求线程执行长任务，等效于拉长接口 RT；\n2. 高峰期大量请求线程被占用，Tomcat 线程池可能被耗尽，新的请求进不了队列，形成全链路反压；\n\n缓解手段：改用有界队列 + 快速失败并向上游返回限流信号，或把导出任务改异步化（任务表 + 补偿）。在面试中答出「反压会传导到入口层」这一点，通常是加分项。';
var AI_TEXT_G1 = 'G1 三句话版本：① 堆被切成等大 Region，回收以 Region 为单位挑「垃圾最多、回收价值最高」的先收；② 老年代占用越过 IHOP（默认 45%）触发并发标记，标记完成后按轮次做混合回收；③ 标记赶不上分配速度会退化 FullGC——看到 to-space exhausted 就要查大对象与 Region 大小。面试官若追问，往「可预测停顿」和「humongous 大对象」两个点引。';
var AI_TEXT_VARIANTS = '基于本题的三个变式追问链：\n\n1. 边界条件型——如果把某项前提条件去掉（如并发场景、默认容量），结论怎么变？\n2. 源码细节型——关键方法的执行路径里，最容易答错的分支是什么？\n3. 工程落地型——结合你简历里的项目，这道题的参数/方案你是怎么定的？\n\n建议按「结论 → 条件 → 反例」三步作答，控制在 90 秒内。';
var AI_TEXT_DEFAULT = '好的，我们从两个角度看：\n\n1. 机制层——先把概念的主干流程说清楚，确认没有口径偏差；\n2. 工程层——结合你题目上下文里的实际场景，给出参数选择与常见坑的组合建议。\n\n（原型演示：AI 回复经 SSE delta 逐字上屏，配额按次扣减）';
function aiReply(text) {
  if (/CallerRuns|反压/.test(text)) { return AI_TEXT_CALLERRUNS; }
  if (/G1|GC|回收/.test(text)) { return AI_TEXT_G1; }
  if (/变式|追问|出题/.test(text)) { return AI_TEXT_VARIANTS; }
  return AI_TEXT_DEFAULT;
}
function seedSessions() {
  return [
    { id:'s1', title:'线程池 CallerRuns 的风险', qid:'j-threadpool', msgs:[
      { role:'ai', text:'你好，我是 AI 助教。当前会话源自题目「线程池的核心参数有哪些？提交一个任务后的执行流程是怎样的？」，9 维内容已注入上下文。', ctx:true },
      { role:'user', text:'CallerRunsPolicy 在 Web 场景下有什么风险？' },
      { role:'ai', text: AI_TEXT_CALLERRUNS } ] },
    { id:'s2', title:'G1 混合回收复习', qid:'j-g1', msgs:[
      { role:'ai', text:'好的，本会话上下文：题目「G1 收集器的混合回收是怎么触发的？」。', ctx:true },
      { role:'user', text:'帮我用 3 句话总结 G1 混合回收' },
      { role:'ai', text: AI_TEXT_G1 } ] }
  ];
}
if (!S.sessions || !S.sessions.length) { S.sessions = seedSessions(); }

/* ================= 路由 ================= */
var VIEWS = ['workbench','bank','detail','drill','review','exam','routes','learn','ai','interview'];
function go(r) { location.hash = '#/' + r; }
function closeDrawers() {
  ['fp','auth','authOverlay','mnav'].forEach(function (id) {
    var el = document.getElementById(id);
    if (el) { el.classList.remove('open'); }
  });
}
function showRoute(r, q) {
  if (VIEWS.indexOf(r) < 0) { r = 'workbench'; }
  VIEWS.forEach(function (v) {
    var el = document.getElementById('v-' + v);
    if (el) { el.style.display = (v === r ? 'block' : 'none'); }
  });
  document.querySelectorAll('#nav a, .bottom-nav a, #mnav a').forEach(function (a) {
    a.classList.toggle('active', a.getAttribute('data-r') === r);
  });
  closeDrawers();
  stopExamTimer();
  if (r === 'workbench') { renderWorkbench(); }
  if (r === 'bank') { renderBank(); }
  if (r === 'detail') { renderDetail(q ? q.id : currentDetailId()); }
  if (r === 'drill') { renderDrill(); }
  if (r === 'review') { renderReview(); }
  if (r === 'exam') { renderExam(); if (EX.phase === 'run') { startExamTimer(); } }
  if (r === 'routes') { renderRoutes(); }
  if (r === 'learn') { renderLearn(); }
  if (r === 'ai') { renderAi(); }
  if (r === 'interview') { renderIv(); }
}
function currentDetailId() {
  return bankFiltered().length ? bankFiltered()[0].id : QS[0].id;
}
function routeFromHash() {
  var h = location.hash.replace(/^#\//, '');
  var parts = h.split('?');
  var q = {};
  if (parts[1]) {
    parts[1].split('&').forEach(function (p) {
      var kv = p.split('=');
      q[kv[0]] = decodeURIComponent(kv[1] || '');
    });
  }
  showRoute(parts[0] || 'workbench', q);
}
window.addEventListener('hashchange', routeFromHash);

/* ================= 顶栏：用户态 / AI 配额 ================= */
function renderUserChip() {
  var chip = document.getElementById('userChip');
  if (!chip) { return; }
  if (S.user) {
    chip.innerHTML = '<div class="q-ico" style="background:var(--lab-brand-weak);color:var(--lab-brand);font-weight:700">张</div><span class="small hide-mobile">' + esc(S.user.name) + '</span>';
  } else {
    chip.innerHTML = '<div class="q-ico">👤</div><span class="small hide-mobile">游客 · 登录</span>';
    chip.classList.add('guest');
  }
}
function updateQuotaChip() {
  var used = S.ai.used, limit = aiCfg().qa;
  ['quotaChip', 'quotaChip2'].forEach(function (id) {
    var el = document.getElementById(id);
    if (!el) { return; }
    el.textContent = 'AI ' + used + '/' + limit;
    el.classList.toggle('tag-danger', used >= limit);
  });
  var iv = document.getElementById('ivQuotaTop');
  if (iv) { iv.textContent = '今日 ' + S.iv.used + '/' + aiCfg().iv + ' 场'; }
}

/* ================= 登录 / 注册 / 微信扫码 mock（U1 / U2） ================= */
var WX_STATE = 'wait'; // wait -> scanned -> ok
function openAuth(tab) {
  WX_STATE = 'wait';
  var ov = document.getElementById('authOverlay'), drawer = document.getElementById('auth');
  ov.classList.add('open'); drawer.classList.add('open');
  authTab(tab || (S.user ? 'me' : 'login'));
}
function closeAuth() {
  document.getElementById('authOverlay').classList.remove('open');
  document.getElementById('auth').classList.remove('open');
}
function authTab(t) {
  ['login','register','wechat','me'].forEach(function (x) {
    var p = document.getElementById('auth-p-' + x);
    if (p) { p.style.display = (x === t ? 'block' : 'none'); }
    var b = document.getElementById('auth-t-' + x);
    if (b) { b.classList.toggle('active', x === t); b.style.display = (S.user && x === 'me') || (!S.user && x === 'me') ? (S.user ? 'inline-flex' : 'none') : ''; }
  });
  document.querySelectorAll('.auth-tab').forEach(function (b) {
    b.classList.toggle('hide-me', !S.user && b.getAttribute('data-t') === 'me');
  });
  if (t === 'me') {
    var name = document.getElementById('meName');
    if (name) { name.textContent = S.user ? S.user.name : ''; }
  }
  if (t === 'wechat') { renderWx(); }
}
function doLogin() {
  var u = document.getElementById('liUser').value.trim();
  var p = document.getElementById('liPass').value;
  if (!u || !p) { toast('请输入用户名与密码（U1101）'); return; }
  S.user = { name: u === 'xiaozhang' ? '小张' : u, role:'user' };
  save(); renderUserChip(); closeAuth();
  toast('登录成功 · 已解锁题目详情 9 维题解');
  routeFromHash();
}
function doRegister() {
  var u = document.getElementById('rgUser').value.trim();
  var p1 = document.getElementById('rgPass').value;
  var p2 = document.getElementById('rgPass2').value;
  if (u.length < 4 || u.length > 50) { toast('用户名需 4~50 位（U1101）'); return; }
  if (p1.length < 6) { toast('密码强度不足（U1102）'); return; }
  if (p1 !== p2) { toast('两次密码不一致'); return; }
  if (u === 'admin') { toast('U4101 用户名已被占用 · 换一个试试'); return; }
  S.user = { name: u, role:'user' };
  save(); renderUserChip(); closeAuth();
  toast('注册成功并自动登录（mock）');
  routeFromHash();
}
function logout() {
  S.user = null; save(); renderUserChip(); closeAuth();
  toast('已退出登录 · 切回游客态（详情受 B2101 门禁）');
  routeFromHash();
}
function resetDemo() {
  try { localStorage.removeItem(LS_KEY); } catch (e) { /* ignore */ }
  location.hash = '#/workbench';
  location.reload();
}
function renderWx() {
  var box = document.getElementById('qrBox'), tip = document.getElementById('wxTip'), btn = document.getElementById('wxBtn');
  if (!box) { return; }
  var cells = '', x, y;
  var on = function (i, j) { return (i * j * 7 + i * 3 + j * 11) % 3 === 0; };
  for (y = 0; y < 10; y++) {
    for (x = 0; x < 10; x++) {
      var corner = (x < 3 && y < 3) || (x > 6 && y < 3) || (x < 3 && y > 6);
      var mark = corner ? (x === 1 && y === 1) || (x === 8 && y === 1) || (x === 1 && y === 8) ||
        cornerEdge(x, y) : on(x, y);
      cells += '<i class="' + (mark ? '' : 'off') + '"></i>';
    }
  }
  box.innerHTML = cells;
  tip.textContent = WX_STATE === 'wait' ? '请使用微信扫一扫（mock 二维码）' : WX_STATE === 'scanned' ? '已扫码，请在手机上确认登录' : '登录成功！';
  if (WX_STATE === 'wait') {
    btn.style.display = 'inline-flex';
    btn.textContent = '📲 模拟手机扫码（原型快捷键）';
    btn.onclick = wxScan;
  } else if (WX_STATE === 'scanned') {
    btn.style.display = 'inline-flex';
    btn.textContent = '✅ 模拟手机确认登录';
    btn.onclick = wxConfirm;
  } else {
    btn.style.display = 'none';
  }
  if (WX_STATE === 'ok') {
    S.user = { name:'微信用户', role:'user' };
    save(); renderUserChip();
    setTimeout(function () { closeAuth(); routeFromHash(); }, 700);
  }
}
function cornerEdge(x, y) { return x === 0 || x === 2 || y === 0 || y === 2 ? (x >= 0 && x <= 2 || x >= 7 && x <= 9) && (y >= 0 && y <= 2 || y >= 7 && y <= 9) : false; }
function wxScan() {
  WX_STATE = 'scanned';
  renderWx();
}
function wxConfirm() {
  if (WX_STATE === 'scanned') { WX_STATE = 'ok'; renderWx(); }
}
window.onThemeChange = function () { routeFromHash(); };

/* ================= 题库中心（四岗位 + 多维筛选 + 实时关键词） ================= */
var bankState = { pos:'java', cat:'', kn:'', diff:0, freq:0, ent:'', st:'', kw:'', sort:'hot', page:1 };
var PAGE_SIZE = 8;
function togglePos(pos) {
  if (TAX[pos].locked) { toast(TAX[pos].name + '岗位建设中：入口已就绪，配额待定，后续开放'); }
  bankState = { pos:pos, cat:'', kn:'', diff:0, freq:0, ent:'', st:'', kw:'', sort:'hot', page:1 };
  renderBank();
}
function setF(key, val) {
  bankState[key] = bankState[key] === val ? '' : val;
  if (key === 'cat') { bankState.kn = ''; }
  bankState.page = 1;
  renderBank();
}
function setSort(v) { bankState.sort = v; renderBank(); }
function bankKw(v) { bankState.kw = v.trim(); bankState.page = 1; renderBankList(); renderBankCount(); }
function bankFiltered() {
  var kw = bankState.kw.toLowerCase();
  return QS.filter(function (q) {
    if (q.pos !== bankState.pos) { return false; }
    if (bankState.cat && q.cat !== bankState.cat) { return false; }
    if (bankState.kn && q.kn !== bankState.kn) { return false; }
    if (bankState.diff && q.d !== +bankState.diff) { return false; }
    if (bankState.freq && q.f !== +bankState.freq) { return false; }
    if (bankState.ent && q.ent.indexOf(bankState.ent) < 0) { return false; }
    if (bankState.st && q.st !== bankState.st) { return false; }
    if (kw && (q.title + ' ' + q.tags.join(' ') + ' ' + catName(q.pos, q.cat) + ' ' + knName(q.pos, q.kn)).toLowerCase().indexOf(kw) < 0) { return false; }
    return true;
  }).sort(function (a, b) {
    if (bankState.sort === 'diff') { return b.d - a.d || b.views - a.views; }
    if (bankState.sort === 'freq') { return a.f - b.f || b.views - a.views; }
    return b.views - a.views;
  });
}
function fitemHtml(label, n, active, fn) {
  return '<div class="fitem' + (active ? ' active' : '') + '" onclick="' + fn + '"><span class="truncate">' + esc(label) + '</span><span class="n">' + n + '</span></div>';
}
function renderBank() {
  var pos = TAX[bankState.pos];
  document.getElementById('bankTabs').innerHTML = Object.keys(TAX).map(function (p) {
    var t = TAX[p];
    var label = t.name + ' ' + (p === 'java' ? 500 : p === 'frontend' ? 300 : '');
    var lockCls = t.locked ? ' locked' : '';
    return '<div class="pos-tab' + (p === bankState.pos ? ' active' : '') + lockCls + '" onclick="togglePos(\'' + p + '\')">' + label + (t.locked ? ' 🚧' : '') + '</div>';
  }).join('');
  if (pos.locked) {
    document.getElementById('bankPanel').innerHTML = '';
    document.getElementById('bankList').innerHTML =
      '<div class="card" style="padding:var(--lab-space-8);text-align:center">' +
      '<div style="font-size:40px">🚧</div><h3 style="margin:var(--lab-space-3) 0">' + pos.name + '岗位建设中</h3>' +
      '<p class="muted small">position 记录与前端入口已就位（灰态），配额待定；补题后开放。<br>扩展原则：新增岗位 = 数据插入，不新增服务、不改表结构（01 §2）。</p></div>';
    renderBankCount();
    return;
  }
  renderBankPanel();
  renderBankList();
  renderBankCount();
}
function renderBankPanel() {
  var pos = bankState.pos;
  var pool = QS.filter(function (q) { return q.pos === pos; });
  var cnt = function (fn) { return pool.filter(fn).length; };
  var html = '<div class="fgrp"><div class="ft">分类</div>';
  html += fitemHtml('全部分类', pool.length, !bankState.cat, "setF('cat','')");
  TAX[pos].cats.forEach(function (c) {
    var n = cnt(function (q) { return q.cat === c.slug; });
    if (n) { html += fitemHtml(c.name, n, bankState.cat === c.slug, "setF('cat','" + c.slug + "')"); }
  });
  html += '</div><div class="fgrp"><div class="ft">知识点</div>';
  var nodes = [];
  TAX[pos].cats.forEach(function (c) {
    if (bankState.cat && c.slug !== bankState.cat) { return; }
    c.nodes.forEach(function (nd) {
      var n = cnt(function (q) { return q.kn === nd[0]; });
      if (n) { nodes.push([nd[0], nd[1] + (WHITELIST[pos].indexOf(nd[0]) >= 0 ? ' ·高频池' : ''), n]); }
    });
  });
  nodes.sort(function (a, b) { return b[2] - a[2]; });
  nodes.slice(0, 8).forEach(function (nd) {
    html += fitemHtml(nd[1], nd[2], bankState.kn === nd[0], "setF('kn','" + nd[0] + "')");
  });
  html += '</div><div class="fgrp"><div class="ft">难度</div><div class="row wrap" style="gap:8px">';
  [1, 2, 3].forEach(function (d) {
    html += '<span class="tag' + (bankState.diff === d ? ' tag-brand' : '') + '" style="cursor:pointer" onclick="setF(\'diff\',' + d + ')">' +
      ['简单', '中等', '困难'][d - 1] + ' ' + cnt(function (q) { return q.d === d; }) + '</span>';
  });
  html += '</div></div><div class="fgrp"><div class="ft">频度（R05 白名单约束）</div><div class="row wrap" style="gap:8px">';
  [1, 2, 3].forEach(function (f) {
    html += '<span class="tag tag-freq' + f + (bankState.freq === f ? ' tag-brand' : '') + '" style="cursor:pointer" onclick="setF(\'freq\',' + f + ')">' +
      ['', '高频', '常考', '拓展'][f] + ' ' + cnt(function (q) { return q.f === f; }) + '</span>';
  });
  html += '</div></div><div class="fgrp"><div class="ft">企业高频标签</div>';
  var ents = {};
  pool.forEach(function (q) { q.ent.forEach(function (e) { ents[e] = (ents[e] || 0) + 1; }); });
  Object.keys(ents).sort(function (a, b) { return ents[b] - ents[a]; }).forEach(function (e) {
    html += fitemHtml(e, ents[e], bankState.ent === e, "setF('ent','" + e + "')");
  });
  html += '</div><div class="fgrp"><div class="ft">学习状态</div>';
  html += fitemHtml('全部状态', pool.length, !bankState.st, "setF('st','')");
  ['new','learn','review','master'].forEach(function (st) {
    var n = cnt(function (q) { return q.st === st; });
    if (n) { html += fitemHtml(ST_NAME[st], n, bankState.st === st, "setF('st','" + st + "')"); }
  });
  html += '</div>';
  document.getElementById('bankPanel').innerHTML = html;
}
function renderBankList() {
  var list = bankFiltered();
  var pages = Math.max(1, Math.ceil(list.length / PAGE_SIZE));
  if (bankState.page > pages) { bankState.page = pages; }
  var slice = list.slice((bankState.page - 1) * PAGE_SIZE, bankState.page * PAGE_SIZE);
  var box = document.getElementById('bankList');
  if (!slice.length) {
    box.innerHTML = '<div class="card" style="padding:var(--lab-space-8);text-align:center"><div style="font-size:36px">🔍</div><p class="muted" style="margin-top:var(--lab-space-3)">没有匹配的题目，试试放宽筛选条件。</p></div>';
  } else {
    box.innerHTML = slice.map(function (q) {
      return '<div class="card qcard" onclick="openDetail(\'' + q.id + '\')">' +
        '<div class="row-between"><div class="qtitle">' + esc(q.title) + '</div>' + stTag(q.st) + '</div>' +
        '<div class="qmeta"><span class="tag tag-brand">' + TAX[q.pos].name + '</span><span>' +
        esc(catName(q.pos, q.cat)) + ' / ' + esc(knName(q.pos, q.kn)) + '</span>' + diffHtml(q.d) + freqHtml(q.f) +
        q.ent.map(function (e) { return '<span class="tag">' + esc(e) + '</span>'; }).join('') +
        q.tags.map(function (t) { return '<span class="tag">#' + esc(t) + '</span>'; }).join('') +
        '<span style="margin-left:auto">👁 ' + q.views + '</span><span>' + q.dt + '</span></div></div>';
    }).join('');
  }
  var pager = document.getElementById('bankPager');
  if (pages <= 1) { pager.innerHTML = '<span class="muted small">共 ' + list.length + ' 题 · 单页</span>'; return; }
  var btns = '';
  btns += '<button class="btn btn-sm" ' + (bankState.page > 1 ? 'onclick="gotoPage(' + (bankState.page - 1) + ')"' : 'disabled') + '>‹</button>';
  for (var p = 1; p <= pages; p++) {
    if (pages > 7 && p > 2 && p < pages - 1 && Math.abs(p - bankState.page) > 1) {
      if (p === 3) { btns += '<span class="muted small" style="padding:0 4px">…</span>'; }
      continue;
    }
    btns += '<button class="btn btn-sm' + (p === bankState.page ? ' btn-primary' : '') + '" onclick="gotoPage(' + p + ')">' + p + '</button>';
  }
  btns += '<button class="btn btn-sm" ' + (bankState.page < pages ? 'onclick="gotoPage(' + (bankState.page + 1) + ')"' : 'disabled') + '>›</button>';
  pager.innerHTML = btns;
}
function renderBankCount() {
  var el = document.getElementById('bankCount');
  if (!el) { return; }
  var pool = QS.filter(function (q) { return q.pos === bankState.pos; });
  var f = bankFiltered();
  var cond = [];
  if (bankState.cat) { cond.push(catName(bankState.pos, bankState.cat)); }
  if (bankState.kn) { cond.push(knName(bankState.pos, bankState.kn)); }
  if (bankState.diff) { cond.push(['简单', '中等', '困难'][bankState.diff - 1]); }
  if (bankState.freq) { cond.push(['', '高频', '常考', '拓展'][bankState.freq]); }
  if (bankState.ent) { cond.push(bankState.ent); }
  if (bankState.st) { cond.push(ST_NAME[bankState.st]); }
  if (bankState.kw) { cond.push('「' + bankState.kw + '」'); }
  el.innerHTML = '已选：' + (cond.length ? esc(cond.join(' · ')) : '全部条件') +
    ' · 匹配 <b>' + f.length + '</b> / ' + pool.length + ' 题（演示集） · 正式目录 ' + TAX[bankState.pos].target + ' 题 · 按最近学习排序';
}
function gotoPage(p) { bankState.page = p; renderBankList(); }

/* ================= 三栏题目详情（目录 + 9 维 + 笔记与 AI 侧栏） ================= */
var DIMS = [
  ['quick', '② 面试速答', 'quick'], ['deep', '③ 深度解析', 'deep'], ['cs', '④ 实战案例', 'case'],
  ['code', '⑤ 代码示例', 'code'], ['pit', '⑥ 常见误区', 'pit'], ['fu', '⑦ 面试官追问', 'fu'],
  ['ver', '⑧ 版本差异', 'ver'], ['rel', '⑨ 关联知识', 'rel']
];
function openDetail(id) {
  if (!S.user) { toast('B2101 请先登录后查看题目详情'); }
  location.hash = '#/detail?id=' + id;
}
function renderDetail(id) {
  var q = qById(id) || QS[0];
  var guest = !S.user;
  document.getElementById('detailHead').innerHTML =
    '<div class="qmeta" style="margin-bottom:var(--lab-space-3)">' +
    '<span class="tag tag-brand">' + TAX[q.pos].name + '</span><span class="tag">' + esc(catName(q.pos, q.cat)) + ' / ' + esc(knName(q.pos, q.kn)) + '</span>' +
    diffHtml(q.d) + freqHtml(q.f) +
    q.ent.map(function (e) { return '<span class="tag">' + esc(e) + '</span>'; }).join('') + '</div>' +
    '<h1 style="font-size:var(--lab-fs-6);line-height:var(--lab-lh-tight)">' + esc(q.title) + '</h1>' +
    '<div class="row small muted" style="margin-top:var(--lab-space-3)">👁 ' + q.views + ' 次学习 · 更新于 ' + q.dt + ' · 来源：07 §6 标杆样题（演示集）</div>';
  var tocHtml = '', bodyHtml = '';
  if (guest) {
    tocHtml = '<div class="muted small" style="padding:6px 10px">登录后解锁目录</div>';
    DIMS.forEach(function (d) { tocHtml += '<a class="toc-locked" onclick="openAuth(\'login\')">🔒 ' + d[1].slice(2) + '</a>'; });
    bodyHtml = '<div class="lock-wrap">' +
      '<div class="ph" style="width:70%"></div><div class="ph" style="width:92%"></div><div class="ph" style="width:58%"></div>' +
      '<div class="ph" style="width:84%"></div><div class="ph" style="width:66%"></div>' +
      '<div class="gate card">' +
      '<div style="font-size:34px">🔒</div>' +
      '<h3 style="margin:var(--lab-space-3) 0">登录后查看完整 9 维题解</h3>' +
      '<span class="tag tag-warning">HTTP 403 · B2101 请先登录后查看题目详情</span>' +
      '<p class="muted small" style="margin:var(--lab-space-3) 0">匿名可见题库列表与题目标题；速答/深度解析/代码/追问等 9 维内容为登录权益。</p>' +
      '<div class="row" style="justify-content:center;gap:8px">' +
      '<button class="btn btn-primary" onclick="openAuth(\'login\')">账密登录</button>' +
      '<button class="btn" onclick="openAuth(\'register\')">注册</button>' +
      '<button class="btn btn-weak" onclick="openAuth(\'wechat\')">微信扫码</button>' +
      '</div></div></div>';
  } else {
    var present = DIMS.filter(function (d) { return q[d[0]]; });
    tocHtml = '<div class="muted small" style="padding:6px 10px">本题目录</div>';
    present.forEach(function (d) { tocHtml += '<a href="#d-' + d[0] + '" data-sec="d-' + d[0] + '">' + d[1] + '</a>'; });
    bodyHtml = present.map(function (d) { return dimSection(q, d[0], d[1]); }).join('');
  }
  document.getElementById('detailToc').innerHTML = tocHtml;
  document.getElementById('detailBody').innerHTML = bodyHtml;
  renderDetailSide(q, guest);
  if (!guest) { setTimeout(spyScroll, 60); }
}
function dimSection(q, key, name) {
  var inner = '';
  if (key === 'code') { inner = renderCode(q.code); }
  else if (key === 'fu') {
    inner = q.fu.map(function (f, i) {
      return '<div style="margin-bottom:var(--lab-space-3)"><div class="qa-chip">Q' + (i + 1) + ' ' + esc(f.q) + '</div>' +
        '<p class="small muted" style="margin-top:6px">→ ' + esc(f.h) + '</p></div>';
    }).join('');
  } else if (key === 'rel') {
    inner = q.rel.map(function (slug) {
      return '<span class="qa-chip rel-chip" onclick="gotoKn(\'' + slug + '\')">' + esc(knName(q.pos, slug)) + ' →</span>';
    }).join('');
  } else if (key === 'quick') {
    inner = '<p style="color:var(--lab-text-2)"><b>' + esc(q.quick) + '</b></p>';
  } else {
    var val = q[key];
    inner = String(val).split('\n').map(function (p) { return '<p>' + esc(p) + '</p>'; }).join('');
  }
  return '<div class="dim-sec" id="d-' + key + '"><span class="dim-tag">' + name + '</span>' + inner + '</div>';
}
function renderCode(code) {
  var m = /^```([a-zA-Z]+)\n([\s\S]*)```\s*$/.exec(code.trim());
  var lang = m ? m[1] : 'text';
  var body = m ? m[2] : code;
  return '<div class="code-head"><span class="code-lang">' + lang + ' · R08 已标注</span>' +
    '<button class="btn btn-sm btn-ghost" onclick="copyCode(this)">复制</button></div>' +
    '<pre class="codeblk">' + esc(body) + '</pre>';
}
function copyCode(btn) {
  var pre = btn.parentElement.nextElementSibling;
  var txt = pre.textContent;
  if (navigator.clipboard && navigator.clipboard.writeText) {
    navigator.clipboard.writeText(txt).then(function () { toast('代码已复制到剪贴板'); },
      function () { toast('复制失败，请手动选择复制'); });
  } else { toast('当前环境不支持剪贴板 API，请手动选择'); }
}
function gotoKn(slug) {
  bankState.pos = QS.filter(function (q) { return q.kn === slug; })[0] ? QS.filter(function (q) { return q.kn === slug; })[0].pos : bankState.pos;
  bankState.cat = ''; bankState.kn = slug; bankState.page = 1;
  go('bank');
}
function renderDetailSide(q, guest) {
  var fav = S.favs.indexOf(q.id) >= 0;
  var wrong = S.wrong.filter(function (w) { return w.id === q.id; }).length > 0;
  var note = S.notes[q.id] ? S.notes[q.id].text : '';
  document.getElementById('detailSide').innerHTML =
    '<div class="card side-block"><h3 class="small" style="margin-bottom:var(--lab-space-4)">学习操作' + (guest ? '（登录后可用）' : '') + '</h3>' +
    '<div class="act-row">' +
    '<div class="act-btn' + (fav ? ' on' : '') + '" onclick="actFav(\'' + q.id + '\')">⭐<br>收藏</div>' +
    '<div class="act-btn' + (q.st === 'learn' ? ' on' : '') + '" onclick="actSt(\'' + q.id + '\',\'learn\')">✓<br>已学</div>' +
    '<div class="act-btn' + (q.st === 'review' ? ' on' : '') + '" onclick="actSt(\'' + q.id + '\',\'review\')">⟳<br>待复习</div>' +
    '<div class="act-btn' + (wrong ? ' on' : '') + '" onclick="actWrong(\'' + q.id + '\')">✗<br>错题</div>' +
    '</div><div class="hairline" style="margin:var(--lab-space-4) 0"></div>' +
    '<div class="row-between small"><span class="muted">SRS 状态</span>' +
    (q.st === 'review' ? '<span class="tag tag-warning">今日到期队列</span>' : '<span class="tag">' + ST_NAME[q.st] + '</span>') + '</div>' +
    '<div class="row-between small" style="margin-top:6px"><span class="muted">高频准入</span><span class="tag tag-freq' + q.f + '">' +
    (WHITELIST[q.pos].indexOf(q.kn) >= 0 ? '知识节点 ∈ 白名单' : '节点不在高频白名单') + '</span></div>' +
    '</div>' +
    '<div class="card side-block"><h3 class="small" style="margin-bottom:var(--lab-space-3)">我的笔记（每题一篇）</h3>' +
    '<textarea class="input note-area" id="noteArea" placeholder="记录你的理解、易忘点、自己的话…（自动保存到演示状态）"' +
    (guest ? ' disabled placeholder="登录后可用笔记"' : '') + '>' + esc(note) + '</textarea>' +
    '<button class="btn btn-sm btn-primary" style="margin-top:var(--lab-space-3)" onclick="saveNote(\'' + q.id + '\')" ' + (guest ? 'disabled' : '') + '>保存笔记</button></div>' +
    '<div class="card side-block"><div class="row-between"><h3 class="small">AI 侧栏</h3><span class="tag tag-warning" id="aiChip2"></span></div>' +
    '<p class="muted small" style="margin:var(--lab-space-2) 0 var(--lab-space-3)">针对本题继续追问 AI 助教（自动携带题目上下文）：</p>' +
    '<div class="row" style="flex-direction:column;align-items:stretch;gap:8px">' +
    '<button class="btn btn-sm" onclick="aiAsk(\'' + q.id + '\',\'这一题帮我出 3 个变式追问\')">「这一题帮我出 3 个变式追问」</button>' +
    '<button class="btn btn-sm" onclick="aiAsk(\'' + q.id + '\',\'用 30 秒版本帮我复述速答\')">「用 30 秒版本帮我复述速答」</button>' +
    '<button class="btn btn-primary btn-sm" onclick="aiAsk(\'' + q.id + '\',\'\')">打开 AI 助教 →</button>' +
    '</div></div>';
  var chip = document.getElementById('aiChip2');
  if (chip) { chip.textContent = S.ai.used + '/' + aiCfg().qa; }
}
function actFav(id) {
  var i = S.favs.indexOf(id);
  if (i >= 0) { S.favs.splice(i, 1); toast('已取消收藏'); } else { S.favs.unshift(id); toast('已收藏 · 加入收藏夹'); }
  save(); renderDetail(id);
}
function actSt(id, st) {
  var q = qById(id);
  if (st === 'review') { toast('已标记待复习 · 进入 SRS 队列'); }
  else { toast('学习状态 → ' + ST_NAME[st] + '（仅改状态，不影响阅读计数）'); }
  setStatus(q, st);
  renderDetail(id);
}
function actWrong(id) {
  var q = qById(id);
  var hit = S.wrong.filter(function (w) { return w.id === id; })[0];
  if (hit) {
    S.wrong = S.wrong.filter(function (w) { return w.id !== id; });
    toast('已移出错题本');
  } else {
    addWrong(q);
    toast('已加入错题本 · 状态同步待复习（L4102 语义）');
  }
  save(); renderDetail(id);
}
function saveNote(id) {
  var v = document.getElementById('noteArea').value;
  if (!v.trim()) { delete S.notes[id]; toast('笔记已清空'); } else { S.notes[id] = { text: v, at: todayShort() }; toast('笔记已保存（每题一篇 · U12）'); }
  save();
}
/* 目录 scrollspy */
function spyScroll() {
  var links = document.querySelectorAll('#detailToc a[data-sec]');
  if (!links.length) { return; }
  var cur = null, y = window.scrollY + 90;
  Array.prototype.forEach.call(links, function (a) {
    var t = document.getElementById(a.getAttribute('data-sec'));
    if (t && t.getBoundingClientRect().top + window.scrollY <= y) { cur = a; }
  });
  Array.prototype.forEach.call(links, function (a) { a.classList.toggle('active', a === cur); });
}
window.addEventListener('scroll', function () {
  var v = document.getElementById('v-detail');
  if (v && v.style.display !== 'none') { spyScroll(); }
}, { passive: true });
/* 详情内上一题 / 下一题（跟随当前筛选序列） */
function detailNav(dir) {
  var list = bankFiltered();
  var id = location.hash.split('id=')[1];
  var i = list.map(function (x) { return x.id; }).indexOf(id);
  if (i < 0) { i = 0; }
  var n = list[i + dir];
  if (n) { openDetail(n.id); } else { toast(dir > 0 ? '已经是最后一题' : '已经是第一题'); }
}

/* ================= 随机刷题（U8） ================= */
var DRILL = { pos:'java', pool:[], i:0, revealed:false };
function setDrillPos(pos) {
  if (TAX[pos].locked) { toast(TAX[pos].name + '岗位建设中，暂无可刷题目'); return; }
  DRILL.pos = pos; buildDrill(); renderDrill();
}
function buildDrill() {
  var pool = QS.filter(function (q) { return q.pos === DRILL.pos; });
  var arr = pool.map(function (q) { return q.id; });
  for (var i = arr.length - 1; i > 0; i--) {
    var j = Math.floor(seeded(i * 7 + 3) * (i + 1));
    var t = arr[i]; arr[i] = arr[j]; arr[j] = t;
  }
  DRILL.pool = arr; DRILL.i = 0; DRILL.revealed = false;
}
function renderDrill() {
  if (!DRILL.pool.length) { buildDrill(); }
  var q = qById(DRILL.pool[DRILL.i]);
  document.getElementById('drillPos').innerHTML = Object.keys(TAX).map(function (p) {
    return '<span class="tag' + (p === DRILL.pos ? ' tag-brand' : '') + (TAX[p].locked ? ' locked' : '') +
      '" style="cursor:pointer" onclick="setDrillPos(\'' + p + '\')">' + TAX[p].name + (TAX[p].locked ? ' 🚧' : '') + '</span>';
  }).join('');
  document.getElementById('drillBody').innerHTML =
    '<div class="qmeta" style="margin-bottom:var(--lab-space-3)"><span class="tag">' + esc(catName(q.pos, q.cat)) + ' / ' + esc(knName(q.pos, q.kn)) + '</span>' +
    diffHtml(q.d) + freqHtml(q.f) + stTag(q.st) + '</div>' +
    '<h2 style="font-size:var(--lab-fs-5);margin-bottom:var(--lab-space-5)">' + esc(q.title) + '</h2>' +
    (DRILL.revealed
      ? '<div class="dim-tag">② 面试速答（先自己说一遍再对照）</div><p style="color:var(--lab-text-2);margin-top:8px">' + esc(q.quick) + '</p>' +
        '<a class="small" style="margin-top:var(--lab-space-3);display:inline-block" onclick="openDetail(\'' + q.id + '\')">查看完整 9 维题解 →</a>'
      : '<button class="btn btn-weak" onclick="revealDrill()">亮出速答（先自己说一遍）</button>') +
    '<div class="grade-btns">' +
    '<div class="grade-btn g0" onclick="gradeDrill(0)"><div class="g1">😅 不会</div><div class="g2">加入错题本 · SRS 重置</div></div>' +
    '<div class="grade-btn g1" onclick="gradeDrill(1)"><div class="g1">🤔 模糊</div><div class="g2">重复当前间隔</div></div>' +
    '<div class="grade-btn g2" onclick="gradeDrill(2)"><div class="g1">😎 掌握</div><div class="g2">标记已掌握</div></div>' +
    '</div>';
  document.getElementById('drillProg').textContent = '本组进度 ' + (DRILL.i + 1) + '/' + DRILL.pool.length;
}
function revealDrill() { DRILL.revealed = true; renderDrill(); }
function gradeDrill(level) {
  var q = qById(DRILL.pool[DRILL.i]);
  if (level === 0) { addWrong(q); toast('已加入错题本 · 状态转待复习（L4102）'); }
  else if (level === 1) { toast('标记模糊 · 间隔保持不变'); }
  else { setStatus(q, 'master'); toast('标记已掌握 · 同步学习状态'); }
  if (DRILL.i < DRILL.pool.length - 1) { DRILL.i++; DRILL.revealed = false; renderDrill(); }
  else { toast('本组刷完，共 ' + DRILL.pool.length + ' 题 · 重新洗牌'); buildDrill(); renderDrill(); }
}
function drillNav(dir) {
  var n = DRILL.i + dir;
  if (n < 0 || n >= DRILL.pool.length) { toast('没有更多了'); return; }
  DRILL.i = n; DRILL.revealed = false; renderDrill();
}

/* ================= SRS 今日复习（U13） ================= */
var RQ = [];
function renderReview() {
  var queue = QS.filter(function (q) { return q.st === 'review'; });
  var total = queue.length;
  /* 仅在队列规模变化（掌握移出 / 新加错）时重建；否则保留旋转排序（模糊/忘了排队尾） */
  if (!RQ.length || RQ._total !== total) {
    RQ = queue.map(function (q) { return q.id; });
    RQ._total = total;
  }
  var head = document.getElementById('reviewHead');
  head.innerHTML = '<h2 style="font-size:var(--lab-fs-6)">今日复习</h2>' +
    '<span class="tag tag-warning">' + RQ.length + ' 题待复习</span>' +
    '<span class="muted small">SRS 间隔：1 / 2 / 4 / 7 / 15 / 30 / 60 天</span>';
  var box = document.getElementById('reviewBody');
  if (!RQ.length) {
    box.innerHTML = '<div class="card" style="padding:var(--lab-space-8);text-align:center">' +
      '<div style="font-size:44px">🎉</div><h3 style="margin:var(--lab-space-3) 0">今日复习已完成</h3>' +
      '<p class="muted small">队列清空：忘了→重置 1 天期，掌握→进入下一间隔。去题库学新题，或明天再来。</p>' +
      '<button class="btn btn-primary" style="margin-top:var(--lab-space-4)" onclick="go(\'bank\')">去题库学新题 →</button></div>';
    return;
  }
  var q = qById(RQ[0]);
  var done = RQ._total - RQ.length;
  box.innerHTML =
    '<div class="card drill-card" style="padding:var(--lab-space-6)">' +
    '<div class="row-between"><span class="tag tag-warning">阶段到期 · 今日队列</span><span class="muted small">记忆反馈评分（L1102：rating 三档）</span></div>' +
    '<h2 style="font-size:var(--lab-fs-5);margin:var(--lab-space-4) 0">' + esc(q.title) + '</h2>' +
    '<p class="muted small" style="margin-bottom:var(--lab-space-5)">先口头复述，再点记忆反馈；答完可点「查看题解」对照。</p>' +
    '<div class="grade-btns">' +
    '<div class="grade-btn g0" onclick="gradeReview(0)"><div class="g1">忘了</div><div class="g2">重置到 1 天期 · 明日再来</div></div>' +
    '<div class="grade-btn g1" onclick="gradeReview(1)"><div class="g1">模糊</div><div class="g2">重复当前间隔 · 排队尾</div></div>' +
    '<div class="grade-btn g2" onclick="gradeReview(2)"><div class="g1">掌握</div><div class="g2">阶段 +1 · 移出队列</div></div>' +
    '</div>' +
    '<div class="row-between" style="margin-top:var(--lab-space-4)"><button class="btn btn-sm" onclick="openDetail(\'' + q.id + '\')">查看完整题解</button>' +
    '<span class="muted small">今日进度 ' + done + '/' + RQ._total + ' · 剩余 ' + RQ.length + ' 题</span></div>' +
    '<div class="progress" style="margin-top:8px"><i style="width:' + (RQ._total ? Math.round(done * 100 / RQ._total) : 100) + '%"></i></div>' +
    '</div>';
  var side = document.getElementById('reviewQueue');
  side.innerHTML = RQ.map(function (id, i) {
    var qq = qById(id);
    return '<div class="mini-item"><span class="tag ' + (i === 0 ? 'tag-warning' : '') + '">' + (i === 0 ? '当前' : '排队') + '</span>' +
      '<span class="flex1 truncate" style="font-size:var(--lab-fs-2)">' + esc(qq.title) + '</span></div>';
  }).join('');
}
function gradeReview(level) {
  var id = RQ[0];
  var q = qById(id);
  if (level === 0) { toast('已重置到 1 天期，明天见'); RQ.push(RQ.shift()); }
  else if (level === 1) { toast('标记模糊 · 排到队尾'); RQ.push(RQ.shift()); }
  else { setStatus(q, 'master'); toast('掌握 ✓ 阶段 +1 · 同步学习状态为已掌握'); RQ.shift(); }
  save();
  renderReview();
}

/* ================= 模拟考试（U16：配置 → 计时答题 → 自评交卷 → 报告） ================= */
var EX = { phase:'list' };
var examTimer = null;
function stopExamTimer() {
  if (examTimer) { clearInterval(examTimer); examTimer = null; }
}
function examPanel(pid) {
  ['ex-list','ex-run','ex-grade','ex-report'].forEach(function (x) {
    document.getElementById(x).style.display = (x === pid ? 'block' : 'none');
  });
}
function renderExam() {
  if (EX.phase === 'run') { renderExamRun(); examPanel('ex-run'); }
  else if (EX.phase === 'grade') { renderExamGrade(); examPanel('ex-grade'); }
  else if (EX.phase === 'report') { examPanel('ex-report'); }
  else { examPanel('ex-list'); renderExamHist(); }
}
function renderExamHist() {
  var hist = document.getElementById('exHist');
  if (!hist) { return; }
  hist.innerHTML = S.examHist.map(function (h) {
    return '<tr><td>' + esc(h.paper) + '</td><td><b style="color:' + (h.score >= 80 ? 'var(--lab-success)' : h.score >= 60 ? 'var(--lab-chart-2)' : 'var(--lab-danger)') + '">' + h.score + '</b></td>' +
      '<td>' + h.n + '</td><td>' + h.used + ' 分钟</td><td><span class="tag tag-success">已交卷</span></td><td>' + h.at + '</td></tr>';
  }).join('');
}
function startExam(pid) {
  var p = PAPERS[pid];
  EX = { phase:'run', p:p, idx:0, ans:{}, grades:{}, confirm:false, remain:p.min * 60 };
  startExamTimer();
  renderExam();
}
function startExamTimer() {
  stopExamTimer();
  examTimer = setInterval(function () {
    EX.remain--;
    var el = document.getElementById('exTimer');
    if (el) { el.textContent = pad2(Math.floor(EX.remain / 60)) + ':' + pad2(EX.remain % 60); }
    if (EX.remain <= 0) { stopExamTimer(); toast('时间到，自动交卷进入自评'); submitExam(true); }
  }, 1000);
}
function examQids() { return EX.p.ids; }
function renderExamRun() {
  var ids = examQids();
  var i = EX.idx, q = qById(ids[i]);
  var ansN = Object.keys(EX.ans).filter(function (k) { return EX.ans[k]; }).length;
  document.getElementById('exTitle').innerHTML = '<h2 style="font-size:var(--lab-fs-5)">' + esc(EX.p.name) + '</h2>' +
    '<span class="tag"><span id="exAnsN">' + ansN + '</span>/' + ids.length + ' 题已答</span>';
  document.getElementById('exTimer').textContent = pad2(Math.floor(EX.remain / 60)) + ':' + pad2(EX.remain % 60);
  document.getElementById('exQ').innerHTML =
    '<div class="row-between" style="margin-bottom:var(--lab-space-3)"><span class="tag">第 ' + (i + 1) + ' 题 / 共 ' + ids.length + ' 题</span>' +
    '<span class="row">' + diffHtml(q.d) + '<span class="tag">' + esc(catName(q.pos, q.cat)) + '</span></span></div>' +
    '<h3 style="font-size:var(--lab-fs-5);margin-bottom:var(--lab-space-4)">' + esc(q.title) + '</h3>' +
    '<textarea class="input note-area" style="min-height:180px" placeholder="作答区（自动暂存；参考答案在交卷自评时可见）…" oninput="examInput(this.value)">' +
    esc(EX.ans[q.id] || '') + '</textarea>';
  var card = '';
  ids.forEach(function (id, idx) {
    card += '<div class="ans-cell' + (idx === i ? ' cur' : '') + (EX.ans[id] ? ' done' : '') + '" onclick="examJump(' + idx + ')">' + (idx + 1) + '</div>';
  });
  document.getElementById('exCard').innerHTML = card;
}
/* 输入时只暂存并轻量更新答题卡/计数，不重渲染整视图（避免输入框丢焦点） */
function examInput(v) {
  var id = examQids()[EX.idx];
  var had = !!EX.ans[id];
  EX.ans[id] = v;
  if (!had && v) {
    var n = document.getElementById('exAnsN');
    if (n) { n.textContent = Object.keys(EX.ans).filter(function (k) { return EX.ans[k]; }).length; }
    var cells = document.querySelectorAll('#exCard .ans-cell');
    if (cells && cells[EX.idx]) { cells[EX.idx].classList.add('done'); }
  }
}
function examJump(i) { EX.idx = i; renderExamRun(); }
function examPrev() { if (EX.idx > 0) { EX.idx--; renderExamRun(); } else { toast('已经是第一题'); } }
function examNext() {
  var ids = examQids();
  if (EX.idx < ids.length - 1) { EX.idx++; renderExamRun(); } else { submitExam(); }
}
function submitExam(force) {
  if (EX.phase !== 'run') { return; }
  var un = examQids().filter(function (id) { return !EX.ans[id]; }).length;
  if (un > 0 && !force && !EX.confirm) { EX.confirm = true; toast('还有 ' + un + ' 题未作答，再次点击「交卷自评」确认'); return; }
  stopExamTimer();
  EX.phase = 'grade';
  EX.grades = {};
  EX.used = Math.max(1, Math.round((EX.p.min * 60 - EX.remain) / 60));
  renderExam();
}
function renderExamGrade() {
  var ids = examQids();
  var done = Object.keys(EX.grades).length;
  if (done >= ids.length) { buildReport(); return; }
  var i = done, q = qById(ids[i]);
  document.getElementById('gradeBody').innerHTML =
    '<div class="card" style="padding:var(--lab-space-6)">' +
    '<div class="row-between" style="margin-bottom:var(--lab-space-3)"><span class="tag">自评 ' + (i + 1) + ' / ' + ids.length + '</span><span class="muted small">问答题自评制：不会 0 分 / 模糊 60% / 掌握 100%（01 §5）</span></div>' +
    '<h3 style="margin-bottom:var(--lab-space-3)">' + esc(q.title) + '</h3>' +
    '<div class="grid" style="grid-template-columns:1fr 1fr;gap:var(--lab-space-4)">' +
    '<div class="card card-pad" style="box-shadow:none;background:var(--lab-bg-sunken)"><h4 class="small" style="margin-bottom:8px">我的作答</h4><p class="small" style="color:var(--lab-text-2);white-space:pre-wrap">' +
    (EX.ans[q.id] ? esc(EX.ans[q.id]) : '（未作答）') + '</p></div>' +
    '<div class="card card-pad" style="box-shadow:none"><h4 class="small" style="margin-bottom:8px">参考速答（② 维）</h4><p class="small" style="color:var(--lab-text-2)">' + esc(q.quick) + '</p>' +
    '<a class="small" style="margin-top:8px;display:inline-block" onclick="openDetail(\'' + q.id + '\')">对照完整 9 维 →</a></div></div>' +
    '<div class="grade-btns">' +
    '<div class="grade-btn g0" onclick="gradeQ(0)"><div class="g1">😅 不会</div><div class="g2">计 0 分 · 自动加入错题本</div></div>' +
    '<div class="grade-btn g1" onclick="gradeQ(1)"><div class="g1">🤔 模糊</div><div class="g2">计 60%</div></div>' +
    '<div class="grade-btn g2" onclick="gradeQ(2)"><div class="g1">😎 掌握</div><div class="g2">计 100%</div></div>' +
    '</div></div>';
}
function gradeQ(level) {
  var id = examQids()[Object.keys(EX.grades).length];
  EX.grades[id] = level;
  if (level === 0) { addWrong(qById(id)); }
  save();
  renderExamGrade();
}
function buildReport() {
  var ids = examQids();
  var sum = 0;
  ids.forEach(function (id) { sum += [0, 60, 100][EX.grades[id]]; });
  var score = Math.round(sum / ids.length * 10) / 10;
  var catMap = {};
  ids.forEach(function (id) {
    var q = qById(id);
    var c = catName(q.pos, q.cat);
    if (!catMap[c]) { catMap[c] = { sum:0, n:0 }; }
    catMap[c].sum += [0, 60, 100][EX.grades[id]];
    catMap[c].n++;
  });
  S.examHist.unshift({ paper:EX.p.name, score:score, n:ids.length, used:EX.used, at:todayShort() });
  S.examHist = S.examHist.slice(0, 6);
  save();
  EX.report = { score:score, catMap:catMap, ids:ids };
  EX.phase = 'report';
  renderExamReport();
}
function renderExamReport() {
  var r = EX.report;
  examPanel('ex-report');
  renderScoreRing('exRing', r.score, r.score >= 80 ? '--lab-success' : r.score >= 60 ? '--lab-chart-2' : '--lab-danger');
  var cats = Object.keys(r.catMap);
  document.getElementById('exCatBars').innerHTML = cats.map(function (c) {
    var v = Math.round(r.catMap[c].sum / r.catMap[c].n);
    return '<div class="rb"><div class="lb"><span>' + esc(c) + '</span><b>' + v + '%</b></div>' +
      '<div class="progress' + (v >= 80 ? ' success' : v >= 60 ? ' warning' : '') + '"><i style="width:' + v + '%"></i></div></div>';
  }).join('');
  var nameEl = document.getElementById('repName');
  if (nameEl) { nameEl.textContent = EX.p.name; }
  document.getElementById('exReview').innerHTML = r.ids.map(function (id, i) {
    var q = qById(id), lv = EX.grades[id];
    var tag = lv === 2 ? '<span class="tag tag-success">掌握</span>' : lv === 1 ? '<span class="tag tag-warning">模糊</span>' : '<span class="tag tag-danger">不会 · 已加错题</span>';
    return '<div class="mini-item">' + tag + '<span class="flex1 truncate" onclick="openDetail(\'' + id + '\')" style="cursor:pointer">' + esc(q.title) + '</span>' +
      '<span class="muted small">[' + [0, 60, 100][lv] + ' 分]</span></div>';
  }).join('');
  renderExamHist();
}
function backExamList() {
  EX = { phase:'list' };
  renderExam();
}

/* ================= 工作台（U4，全部取自演示状态动态计算） ================= */
function renderWorkbench() {
  var learned = QS.filter(function (q) { return q.st === 'learn'; }).length;
  var mastered = QS.filter(function (q) { return q.st === 'master'; }).length;
  var reviewN = QS.filter(function (q) { return q.st === 'review'; }).length;
  var wbReview = document.getElementById('wbReviewN');
  wbReview.textContent = reviewN;
  var wbReviewSub = document.getElementById('wbReviewSub');
  var stages = [0, 0, 0];
  QS.filter(function (q) { return q.st === 'review'; }).forEach(function (q, i) { stages[i % 3]++; });
  wbReviewSub.textContent = 'SRS 阶段分布：' + stages[0] + ' 题 1 天期 · ' + stages[1] + ' 题 4 天期 · ' + stages[2] + ' 题 15 天期';
  document.getElementById('wbLearned').textContent = learned + mastered;
  document.getElementById('wbMastered').textContent = mastered ? '含已掌握 ' + mastered + ' 题' : '目标 500 · 演示集 34';
  document.getElementById('wbWrong').textContent = S.wrong.length;
  document.getElementById('wbFav').textContent = S.favs.length;
  var cont = qById('j-synch');
  document.getElementById('wbContinue').innerHTML =
    '<span class="ct">继续学习 · ' + esc(catName(cont.pos, cont.cat)) + '</span>' +
    '<h2>' + esc(cont.title) + '</h2>' +
    '<span class="p">上次学到深度解析部分 · 已读 3/9 个板块</span>' +
    '<button class="btn btn-primary" onclick="openDetail(\'' + cont.id + '\')">继续学习 →</button>';
  var favs = S.favs.slice(0, 3).map(function (id) { return qById(id); }).filter(Boolean);
  document.getElementById('wbFavs').innerHTML = favs.map(function (q) {
    return '<div class="mini-item" onclick="openDetail(\'' + q.id + '\')" style="cursor:pointer"><span class="q-ico">★</span>' +
      '<span class="flex1 truncate">' + esc(q.title) + '</span><span class="muted small">' + q.dt + '</span></div>';
  }).join('') || '<p class="muted small" style="padding:8px 0">收藏夹空空如也，去题库收藏几道高频题吧。</p>';
  renderHeatmap('hm-mini', 45, 13);
}

/* ================= 学习路线与专题题单（U15，进度可勾选联动） ================= */
var routeSel = 'r1';
function routeProgOf(rid) {
  if (!S.routeProg[rid]) { S.routeProg[rid] = ROUTES[rid].stages.map(function () { return false; }); }
  return S.routeProg[rid];
}
function renderRoutes() {
  var cards = Object.keys(ROUTES).map(function (rid) {
    var r = ROUTES[rid], prog = routeProgOf(rid);
    var pct = Math.round(prog.filter(Boolean).length / prog.length * 100);
    return '<div class="card route-card' + (rid === routeSel ? ' sel' : '') + '" onclick="selectRoute(\'' + rid + '\')">' +
      '<div class="row-between"><h3>' + esc(r.name) + '</h3><span class="tag ' + r.cls + '">' + r.lv + '</span></div>' +
      '<p class="muted small" style="margin:var(--lab-space-2) 0">' + esc(r.desc) + '</p>' +
      '<div class="progress' + (pct === 100 ? ' success' : '') + '"><i style="width:' + pct + '%"></i></div>' +
      '<div class="row-between small" style="margin-top:var(--lab-space-2)"><span class="muted">我的进度 ' + pct + '%</span><span class="muted">已完成 ' + prog.filter(Boolean).length + ' / ' + prog.length + ' 阶段</span></div></div>';
  }).join('');
  document.getElementById('routeCards').innerHTML = cards;
  var r = ROUTES[routeSel], prog = routeProgOf(routeSel);
  var detail = '<div class="card-hd"><h3>' + esc(r.name) + ' · 阶段清单</h3><span class="sub">按 stage 粒度打勾（01 §5：内容与进度分离）</span></div>';
  r.stages.forEach(function (st, i) {
    var ck = prog[i] ? ' on' : '';
    detail += '<div class="stage-item"><div class="ck' + ck + '" onclick="toggleStage(\'' + routeSel + '\',' + i + ')">' + (prog[i] ? '✓' : '') + '</div>' +
      '<div class="flex1"><b class="small">' + esc(st.name) + '</b>' +
      '<div class="row wrap" style="gap:6px;margin-top:6px">' +
      st.ids.map(function (id) { var q = qById(id); return '<span class="tag" style="cursor:pointer" onclick="event.stopPropagation();openDetail(\'' + id + '\')" title="' + esc(q.title) + '">' + esc(q.title.slice(0, 22)) + '… ' + stTag(q.st) + '</span>'; }).join('') +
      '</div></div></div>';
  });
  document.getElementById('routeDetail').innerHTML = detail;
  var pl = Object.keys(PLAYLISTS).map(function (pid) {
    var p = PLAYLISTS[pid];
    if (!S.plProg[pid]) { S.plProg[pid] = {}; }
    var doneN = p.ids.filter(function (id) { return S.plProg[pid][id]; }).length;
    var rows = p.ids.map(function (id) {
      var q = qById(id), on = S.plProg[pid][id];
      return '<div class="pl-row" onclick="openDetail(\'' + id + '\')"><div class="ck' + (on ? ' on' : '') + '" onclick="event.stopPropagation();togglePl(\'' + pid + '\',\'' + id + '\')">' + (on ? '✓' : '') + '</div>' +
        '<span class="flex1 truncate small">' + esc(q.title) + '</span>' + stTag(q.st) + '</div>';
    }).join('');
    var pct = Math.round(doneN / p.ids.length * 100);
    return '<div class="card" style="padding:var(--lab-space-4);cursor:default"><div class="row-between"><b class="small">' + esc(p.name) + '</b><span class="tag">' + p.kind + '</span></div>' +
      '<div class="row-between small" style="margin:6px 0"><span class="muted">已完成 ' + doneN + '/' + p.ids.length + ' 题</span><b>' + pct + '%</b></div>' +
      '<div class="progress success"><i style="width:' + pct + '%"></i></div>' +
      '<div style="margin-top:8px">' + rows + '</div></div>';
  }).join('');
  document.getElementById('plCards').innerHTML = pl;
}
function selectRoute(rid) { routeSel = rid; renderRoutes(); }
function toggleStage(rid, i) {
  var prog = routeProgOf(rid);
  prog[i] = !prog[i];
  save();
  toast('阶段「' + ROUTES[rid].stages[i].name.replace(/^阶段 \d+ · /, '') + '」' + (prog[i] ? '已打卡 ✓' : '已取消打卡'));
  renderRoutes();
}
function togglePl(pid, qid) {
  var m = S.plProg[pid] || (S.plProg[pid] = {});
  if (m[qid]) { delete m[qid]; } else { m[qid] = true; var q = qById(qid); if (q && q.st === 'new') { setStatus(q, 'learn'); } }
  save();
  renderRoutes();
}

/* ================= 学习中心（多 Tab：数据 / 收藏 / 错题 / 笔记） ================= */
var LEARN = { tab:'data', favPage:1 };
var FAV_PAGE_SIZE = 8;
function setLearnTab(t) {
  LEARN.tab = t;
  renderLearn();
}
function renderLearn() {
  ['data','fav','wrong','note'].forEach(function (t) {
    document.getElementById('lp-' + t).style.display = (t === LEARN.tab ? 'block' : 'none');
    var b = document.getElementById('lt-' + t);
    if (b) { b.classList.toggle('active', t === LEARN.tab); }
  });
  if (LEARN.tab === 'data') {
    var learned = QS.filter(function (q) { return q.st === 'learn'; }).length;
    var mastered = QS.filter(function (q) { return q.st === 'master'; }).length;
    document.getElementById('laLearn').textContent = learned;
    document.getElementById('laMaster').textContent = mastered;
    document.getElementById('laWrong').textContent = S.wrong.length;
    document.getElementById('laAi').textContent = S.ai.used;
    renderTrendChart('trend', [
      { name:'新学', data: Array.from({length:30}, function (_, i) { return Math.round(4 + 6 * Math.abs(Math.sin(i * .7)) + (i % 7 === 0 ? -3 : 0)); }) },
      { name:'复习', data: Array.from({length:30}, function (_, i) { return Math.round(8 + 8 * Math.abs(Math.cos(i * .5))); }) }
    ], { max:24, tipTitle:'近 30 天' });
    renderHeatmap('hm', 90, 15);
    renderRadar('radar', [['基础',88],['集合',81],['并发',72],['JVM',48],['MySQL',56],['Redis',40]], 300);
  }
  if (LEARN.tab === 'fav') { renderFav(); }
  if (LEARN.tab === 'wrong') { renderWrong(); }
  if (LEARN.tab === 'note') { renderNotes(); }
}
function renderFav() {
  var box = document.getElementById('favList');
  var list = S.favs.map(function (id) { return qById(id); }).filter(Boolean);
  var pages = Math.max(1, Math.ceil(list.length / FAV_PAGE_SIZE));
  if (LEARN.favPage > pages) { LEARN.favPage = pages; }
  var slice = list.slice((LEARN.favPage - 1) * FAV_PAGE_SIZE, LEARN.favPage * FAV_PAGE_SIZE);
  if (!list.length) {
    box.innerHTML = '<div class="card" style="padding:var(--lab-space-7);text-align:center"><div style="font-size:34px">⭐</div><p class="muted small" style="margin-top:8px">收藏夹为空。在题目详情页点「收藏」加入。</p></div>';
    document.getElementById('favPager').innerHTML = '';
    return;
  }
  box.innerHTML = '<div class="card tbl-scroll"><table class="tbl"><tr><th>#</th><th>题目</th><th class="hide-mobile">分类</th><th class="hide-mobile">状态</th><th style="width:150px">操作</th></tr>' +
    slice.map(function (q, i) {
      return '<tr><td class="muted small">' + ((LEARN.favPage - 1) * FAV_PAGE_SIZE + i + 1) + '</td>' +
        '<td class="truncate" style="max-width:420px;cursor:pointer" onclick="openDetail(\'' + q.id + '\')">' + esc(q.title) + '</td>' +
        '<td class="hide-mobile small muted">' + esc(catName(q.pos, q.cat)) + '</td><td class="hide-mobile">' + stTag(q.st) + '</td>' +
        '<td><a onclick="openDetail(\'' + q.id + '\')">查看</a> · <a style="color:var(--lab-danger)" onclick="unfav(\'' + q.id + '\')">取消收藏</a></td></tr>';
    }).join('') + '</table></div>' +
    '<p class="muted small" style="margin-top:var(--lab-space-2)">标准分页 page/size · 每页 ' + FAV_PAGE_SIZE + ' 条。</p>';
  var pg = '';
  if (pages > 1) {
    pg += '<button class="btn btn-sm" ' + (LEARN.favPage > 1 ? 'onclick="gotoFavPage(' + (LEARN.favPage - 1) + ')"' : 'disabled') + '>‹</button>';
    for (var p = 1; p <= pages; p++) { pg += '<button class="btn btn-sm' + (p === LEARN.favPage ? ' btn-primary' : '') + '" onclick="gotoFavPage(' + p + ')">' + p + '</button>'; }
    pg += '<button class="btn btn-sm" ' + (LEARN.favPage < pages ? 'onclick="gotoFavPage(' + (LEARN.favPage + 1) + ')"' : 'disabled') + '>›</button>';
  }
  pg += '<span class="muted small" style="padding:0 8px">共 ' + list.length + ' 条 · 第 ' + LEARN.favPage + '/' + pages + ' 页</span>';
  document.getElementById('favPager').innerHTML = pg;
}
function gotoFavPage(p) { LEARN.favPage = p; renderFav(); }
function unfav(id) {
  S.favs = S.favs.filter(function (x) { return x !== id; });
  save(); toast('已取消收藏');
  renderFav();
}
function renderWrong() {
  var box = document.getElementById('wrongList');
  if (!S.wrong.length) {
    box.innerHTML = '<div class="card" style="padding:var(--lab-space-7);text-align:center"><div style="font-size:34px">🎯</div>' +
      '<p class="muted small" style="margin-top:8px">错题本已清空！继续在刷题/考试中收集不会的题。</p></div>';
    return;
  }
  box.innerHTML = S.wrong.map(function (w) {
    var q = qById(w.id);
    if (!q) { return ''; }
    return '<div class="card" style="padding:var(--lab-space-4) var(--lab-space-5)"><div class="row-between">' +
      '<div class="row" style="min-width:0"><span class="tag tag-danger">加错 ' + w.times + ' 次</span>' +
      '<span class="truncate" style="cursor:pointer" onclick="openDetail(\'' + q.id + '\')">' + esc(q.title) + '</span></div>' +
      '<div class="row" style="flex-shrink:0">' + stTag(q.st) +
      '<button class="btn btn-sm btn-primary" onclick="wrongResolve(\'' + q.id + '\')">已掌握并移出</button>' +
      '<button class="btn btn-sm" onclick="openDetail(\'' + q.id + '\')">查看</button></div>' +
      '</div><p class="muted small" style="margin-top:6px">' + esc(catName(q.pos, q.cat)) + ' / ' + esc(knName(q.pos, q.kn)) + ' · 加错于 ' + w.at + '</p></div>';
  }).join('');
}
function wrongResolve(id) {
  var q = qById(id);
  S.wrong = S.wrong.filter(function (w) { return w.id !== id; });
  setStatus(q, 'master');
  save();
  toast('已移出错题本 · 学习状态同步为「已掌握」');
  renderWrong();
}
function renderNotes() {
  var box = document.getElementById('noteList');
  var ids = Object.keys(S.notes);
  if (!ids.length) {
    box.innerHTML = '<div class="card" style="padding:var(--lab-space-7);text-align:center"><div style="font-size:34px">✎</div>' +
      '<p class="muted small" style="margin-top:8px">还没有笔记。在题目详情右侧「我的笔记」写下第一篇。</p></div>';
    return;
  }
  box.innerHTML = ids.map(function (id) {
    var q = qById(id), n = S.notes[id];
    if (!q) { return ''; }
    var shortTxt = n.text.length > 60 ? n.text.slice(0, 60) + '…' : n.text;
    return '<div class="card" style="padding:var(--lab-space-4) var(--lab-space-5)">' +
      '<div class="row-between"><b class="small truncate" style="cursor:pointer" onclick="openDetail(\'' + id + '\')">' + esc(q.title) + '</b>' +
      '<span class="row" style="flex-shrink:0"><span class="muted small">' + n.at + ' 更新</span>' +
      '<button class="btn btn-sm" onclick="openDetail(\'' + id + '\')">编辑</button>' +
      '<button class="btn btn-sm btn-danger" onclick="delNote(\'' + id + '\')">删除</button></span></div>' +
      '<p class="muted small" style="margin-top:6px">' + esc(shortTxt) + '</p></div>';
  }).join('');
}
function delNote(id) {
  delete S.notes[id];
  save(); toast('笔记已删除');
  renderNotes();
}

/* ================= AI 助教（U17：流式上屏 + 配额扣减） ================= */
var curSession = 's1';
var typing = null;
function renderAi() {
  var list = document.getElementById('sessList');
  list.innerHTML = S.sessions.map(function (s) {
    return '<div class="sess-item' + (s.id === curSession ? ' active' : '') + '" onclick="aiSelectSession(\'' + s.id + '\')">' +
      esc(s.title) + '<div class="muted" style="margin-top:2px;font-size:11px">' + (s.qid ? '源自题目 · ' + (qById(s.qid) ? esc(knName(qById(s.qid).pos, qById(s.qid).kn)) : '') : '自由会话') + '</div></div>';
  }).join('');
  var s = S.sessions.filter(function (x) { return x.id === curSession; })[0] || S.sessions[0];
  if (!s) { return; }
  curSession = s.id;
  var body = document.getElementById('chatBody');
  body.innerHTML = s.msgs.map(function (m) {
    return '<div class="bubble ' + m.role + '">' + esc(m.text) + (m.ctx ? '<div class="src">📎 上下文：题目 9 维内容已注入</div>' : '') + '</div>';
  }).join('');
  body.scrollTop = body.scrollHeight;
  updateQuotaChip();
}
function aiSelectSession(id) { curSession = id; renderAi(); }
function aiNewChat() {
  var s = { id:'s' + Date.now(), title:'新会话', qid:null, msgs:[ { role:'ai', text:'你好，我是 AI 助教。可以针对题目追问、要变式题、或让我检查你的作答。' } ] };
  S.sessions.unshift(s);
  curSession = s.id;
  save(); renderAi();
}
function aiAsk(qid, text) {
  var q = qById(qid);
  var s = S.sessions.filter(function (x) { return x.qid === qid; })[0];
  if (!s) {
    s = { id:'s' + Date.now(), title:q.title.slice(0, 14) + '…', qid:qid, msgs:[
      { role:'ai', text:'你好，我是 AI 助教。当前会话源自题目「' + q.title + '」，9 维内容已注入上下文，可以直接针对本题追问。', ctx:true } ] };
    S.sessions.unshift(s);
  }
  curSession = s.id;
  save(); go('ai');
  if (text) {
    setTimeout(function () {
      document.getElementById('chatInput').value = text;
      aiSend();
    }, 120);
  }
}
function aiSend() {
  var inp = document.getElementById('chatInput');
  var v = inp.value.trim();
  if (!v) { return; }
  if (S.ai.used >= aiCfg().qa) { toast('A5101 今日 AI 次数已用完（' + aiCfg().qa + ' 次）· 明日 0 点重置'); return; }
  inp.value = '';
  var s = S.sessions.filter(function (x) { return x.id === curSession; })[0];
  s.msgs.push({ role:'user', text:v });
  S.ai.used++;
  save(); updateQuotaChip();
  renderAi();
  var body = document.getElementById('chatBody');
  var a = document.createElement('div');
  a.className = 'bubble ai caret';
  body.appendChild(a);
  var full = aiReply(v);
  var i = 0;
  clearInterval(typing);
  typing = setInterval(function () {
    i += 2;
    a.textContent = full.slice(0, i);
    body.scrollTop = body.scrollHeight;
    if (i >= full.length) {
      clearInterval(typing);
      a.classList.remove('caret');
      a.textContent = full;
      s.msgs.push({ role:'ai', text:full });
      save();
    }
  }, 18);
}

/* ================= AI 模拟面试（U18：配置 → 多轮问答 → 四维评分） ================= */
var IVQ = {
  java: ['请介绍一下你在项目里是怎么用线程池的，参数是怎么定的？',
    'HashMap 在 JDK 8 做了哪些改进？为什么并发下不推荐用它？',
    'MySQL 索引为什么选 B+ 树？哪些情况下索引会失效？',
    'Redis 缓存和数据库的一致性你是怎么保证的？',
    '线上服务 CPU 飙高，你的排查思路是什么？'],
  frontend: ['介绍一下 Vue 3 的响应式原理，和 Vue 2 的差异是什么？',
    '说说事件循环，宏任务和微任务在浏览器里怎么调度？',
    '组件间通信有哪些方式？跨多层组件你会怎么处理？',
    'HTTP 缓存策略是怎么工作的？线上怎么调试缓存问题？',
    '首屏性能优化你做过哪些？说下量化效果。']
};
var IV_ACK = ['嗯，参数意识不错。追问一个实际场景：',
  '回答有结构，再往深挖一层：',
  '这个点回答到位了。换个角度：',
  '可以。那如果面试官继续追问：'];
var IV_SCORES = {
  java: [['知识深度',82],['表达结构',75],['应变能力',80],['知识漏洞',74]],
  frontend: [['知识深度',79],['表达结构',78],['应变能力',76],['知识漏洞',72]]
};
var IV = { phase:'config' };
function renderIv() {
  ['iv-config','iv-run','iv-report'].forEach(function (x) {
    document.getElementById(x).style.display = (x === 'iv-' + IV.phase ? 'block' : 'none');
  });
  updateQuotaChip();
  if (IV.phase === 'report') { renderRadar('ivRadar', IV_SCORES[IV.pos], 280); }
  if (IV.phase === 'run') {
    var body = document.getElementById('ivBody');
    body.innerHTML = IV.msgs.map(function (m) {
      return '<div class="bubble ' + m.role + '">' + esc(m.text) + '</div>';
    }).join('');
    document.getElementById('ivRound').textContent = '第 ' + Math.min(IV.i, IV.rounds) + ' / ' + IV.rounds + ' 轮';
  }
  var hist = document.getElementById('ivHist');
  if (hist) {
    hist.innerHTML = S.iv.hist.length ? S.iv.hist.map(function (h) {
      return '<div class="mini-item"><span class="tag">' + (h.pos === 'java' ? 'Java' : '前端') + '</span>' +
        '<span class="flex1">四维评分 <b>' + h.score + '</b> / 100</span><span class="muted small">' + h.date + '</span></div>';
    }).join('') : '<p class="muted small">还没有面试记录，开始第一场。</p>';
  }
}
function ivStart() {
  if (S.iv.used >= aiCfg().iv) { toast('今日模拟面试场次已用完（' + aiCfg().iv + ' 场）· 配额独立于助教问答'); return; }
  var pos = document.getElementById('ivPos').value === '前端' ? 'frontend' : 'java';
  var rounds = +document.getElementById('ivRounds').value;
  S.iv.used++;
  save(); updateQuotaChip();
  IV = { phase:'run', pos:pos, rounds:rounds, i:1, msgs:[] };
  renderIv();
  ivStreamQ('【面试官】你好，我们开始。第 1 题：' + IVQ[pos][0]);
}
function ivStreamQ(text) {
  var body = document.getElementById('ivBody');
  var a = document.createElement('div');
  a.className = 'bubble ai caret';
  body.appendChild(a);
  var i = 0;
  clearInterval(typing);
  typing = setInterval(function () {
    i += 2;
    a.textContent = text.slice(0, i);
    body.scrollTop = body.scrollHeight;
    if (i >= text.length) {
      clearInterval(typing);
      a.classList.remove('caret');
      a.textContent = text;
      IV.msgs.push({ role:'ai', text:text });
    }
  }, 16);
}
function ivSend() {
  var inp = document.getElementById('ivInput');
  var v = inp.value.trim();
  if (!v) { return; }
  if (!IV.msgs.length || IV.msgs[IV.msgs.length - 1].role !== 'ai') { toast('面试官提问中，请稍候…'); return; }
  inp.value = '';
  IV.msgs.push({ role:'user', text:v });
  renderIv();
  setTimeout(function () {
    var ack = IV_ACK[(IV.i - 1) % IV_ACK.length];
    if (IV.i >= IV.rounds) {
      ivStreamQ('【面试官】好的，今天的面试到这里。' + ack.replace(/追问.*/, '稍等，我整理一下评分报告……'));
      setTimeout(ivFinish, 1400);
    } else {
      IV.i++;
      ivStreamQ('【面试官】' + ack + '第 ' + IV.i + ' 题：' + IVQ[IV.pos][IV.i - 1]);
    }
  }, 350);
}
function ivFinish() {
  clearInterval(typing);
  IV.phase = 'report';
  S.iv.hist.unshift({ pos:IV.pos, date:todayShort(), score:IV_SCORES[IV.pos][0][1] });
  S.iv.hist = S.iv.hist.slice(0, 5);
  save();
  renderIv();
}
function ivBack() { IV = { phase:'config' }; renderIv(); }

/* ================= 移动端抽屉导航 ================= */
function toggleMnav() { document.getElementById('mnav').classList.toggle('open'); }

/* ================= 启动 ================= */
(function boot() {
  renderUserChip();
  updateQuotaChip();
  routeFromHash();
  renderHeatmap('hm-mini', 45, 13);
})();

/* ============================================================
   prototype · app.admin.js —— 管理端数据与交互逻辑
   对齐：01 §4.2 管理端 A1~A11 ｜ 07 §3 导入 upsert 三态 / §5 R01~R14 ｜ 05 §5.4.7
   目录级口径：Java 500 / 前端 300 全部达标（07 §4），演示行 22 条
   审计日志在会话内动态追加（演示管理写操作 100% 落审计）
   ============================================================ */
'use strict';

/* ================= 题目管理数据（演示行） ================= */
var ADMIN_QS = [
  { id:481, pos:'java', cat:'concurrent', title:'线程池的核心参数有哪些？提交一个任务后的执行流程是怎样的？', d:2, f:1, st:'on', qc:'pass', score:96, ent:'阿里巴巴 / 字节跳动', updated:'12-26', content:'j-threadpool' },
  { id:480, pos:'java', cat:'collections', title:'HashMap 在 JDK 7 和 JDK 8 中的实现有什么区别？', d:2, f:1, st:'on', qc:'pass', score:96, ent:'阿里巴巴', updated:'12-26', content:'j-hashmap' },
  { id:479, pos:'java', cat:'jvm', title:'G1 收集器的混合回收是怎么触发的？', d:3, f:2, st:'draft', qc:'issue', score:55, ent:'—', updated:'12-26', content:'j-g1' },
  { id:478, pos:'java', cat:'mysql', title:'MySQL 为什么用 B+ 树而不是 B 树 / 红黑树做索引？', d:2, f:1, st:'on', qc:'pass', score:94, ent:'腾讯', updated:'12-24', content:'' },
  { id:477, pos:'java', cat:'redis', title:'Redis 缓存穿透、击穿、雪崩的区别与应对方案？', d:2, f:1, st:'on', qc:'pass', score:92, ent:'美团', updated:'12-26', content:'j-redis3p' },
  { id:476, pos:'java', cat:'concurrent', title:'ConcurrentHashMap 在 JDK 8 里是怎么保证并发安全的？', d:2, f:1, st:'on', qc:'pass', score:95, ent:'字节跳动', updated:'12-25', content:'' },
  { id:475, pos:'java', cat:'concurrent', title:'volatile 能保证原子性吗？结合 JMM 说说它的两个语义。', d:3, f:1, st:'on', qc:'issue', score:70, ent:'字节跳动', updated:'12-24', content:'j-volatile' },
  { id:474, pos:'java', cat:'mysql', title:'MySQL 的可重复读（RR）能完全避免幻读吗？', d:3, f:1, st:'on', qc:'pass', score:93, ent:'阿里巴巴', updated:'12-23', content:'' },
  { id:473, pos:'java', cat:'spring', title:'谈谈 Spring Bean 的生命周期与作用域。', d:2, f:1, st:'on', qc:'pass', score:91, ent:'阿里巴巴', updated:'12-23', content:'' },
  { id:472, pos:'java', cat:'spring', title:'哪些场景会导致 Spring 事务失效？', d:3, f:1, st:'draft', qc:'pass', score:88, ent:'美团', updated:'12-22', content:'j-tx' },
  { id:471, pos:'java', cat:'spring', title:'SpringBoot 自动装配的原理是什么？', d:2, f:1, st:'on', qc:'pass', score:90, ent:'字节跳动', updated:'12-21', content:'' },
  { id:470, pos:'java', cat:'mq', title:'如何保证消息队列的消息不丢失？', d:2, f:2, st:'off', qc:'pass', score:89, ent:'美团', updated:'12-19', content:'' },
  { id:469, pos:'java', cat:'design', title:'设计一个秒杀系统，你会怎么考虑？', d:3, f:1, st:'draft', qc:'issue', score:68, ent:'阿里巴巴 / 字节跳动', updated:'12-17', content:'' },
  { id:468, pos:'java', cat:'java-basics', title:'Java 中 String 为什么设计成不可变的？', d:1, f:1, st:'on', qc:'pass', score:87, ent:'—', updated:'12-15', content:'' },
  { id:467, pos:'java', cat:'distributed', title:'常见限流算法有哪些？分别适用什么场景？', d:2, f:2, st:'on', qc:'pass', score:90, ent:'字节跳动', updated:'12-16', content:'' },
  { id:466, pos:'frontend', cat:'vue3', title:'Vue 3 的响应式系统是怎么实现的？和 Vue 2 的 Object.defineProperty 相比有什么区别？', d:2, f:1, st:'on', qc:'pass', score:95, ent:'字节跳动 / 阿里巴巴', updated:'12-25', content:'f-reactivity' },
  { id:465, pos:'frontend', cat:'js-core', title:'说说浏览器的事件循环机制，宏任务和微任务的区别是什么？', d:2, f:1, st:'on', qc:'pass', score:96, ent:'字节跳动', updated:'12-24', content:'f-eventloop' },
  { id:464, pos:'frontend', cat:'html-css', title:'什么是 BFC？哪些场景会触发？', d:2, f:1, st:'on', qc:'pass', score:88, ent:'美团', updated:'12-13', content:'' },
  { id:463, pos:'frontend', cat:'js-core', title:'手写防抖和节流，并说明区别与使用场景。', d:2, f:1, st:'draft', qc:'pass', score:90, ent:'阿里巴巴', updated:'12-20', content:'' },
  { id:462, pos:'frontend', cat:'browser-network', title:'强缓存与协商缓存的区别？浏览器缓存策略是怎样的？', d:2, f:1, st:'on', qc:'pass', score:91, ent:'阿里巴巴', updated:'12-15', content:'' },
  { id:461, pos:'frontend', cat:'typescript', title:'TypeScript 泛型在工具类型里是怎么用的？举几个例子。', d:3, f:2, st:'off', qc:'pass', score:86, ent:'字节跳动', updated:'12-12', content:'' },
  { id:460, pos:'frontend', cat:'browser-network', title:'XSS 与 CSRF 的攻击原理和防御方案？', d:2, f:2, st:'on', qc:'issue', score:85, ent:'—', updated:'12-11', content:'' }
];
var ADMIN_CAT = {
  java: { 'java-basics':'Java 基础与语法', collections:'集合框架', concurrent:'并发编程', jvm:'JVM 与调优', mysql:'MySQL 与存储', redis:'Redis 与缓存', spring:'Spring 生态', distributed:'分布式与微服务', mq:'消息队列', design:'系统设计与场景' },
  frontend: { 'html-css':'HTML/CSS 基础', 'js-core':'JavaScript 核心', typescript:'TypeScript', vue3:'Vue 3 生态', 'browser-network':'浏览器与网络', engineering:'工程化与性能', coding:'手写题与算法场景' }
};

/* ================= 编辑器内容（真实 9 维样题，07 §6 同源） ================= */
var EDITOR_CONTENT = {
  'j-threadpool': { title:'线程池的核心参数有哪些？提交一个任务后的执行流程是怎样的？', quick:'七参数：corePoolSize、maximumPoolSize、keepAliveTime、unit（时间单位）、workQueue、threadFactory、handler。执行流程：核心线程未满先建核心线程；满了先入队列；队列满了再建非核心线程直到最大值；线程数与队列都满才触发拒绝策略。', deep:'ThreadPoolExecutor 七个核心参数：corePoolSize 核心线程数、maximumPoolSize 最大线程数、keepAliveTime+unit 非核心线程空闲存活时间与时间单位、workQueue 任务队列（有界如 ArrayBlockingQueue、无界如 LinkedBlockingQueue、同步移交 SynchronousQueue）、threadFactory（命名与守护属性，排查必备）、RejectedExecutionHandler 拒绝策略（AbortPolicy 抛异常、CallerRunsPolicy 调用者执行、DiscardPolicy 丢弃、DiscardOldestPolicy 丢最旧、可自定义）。执行流程：提交任务后若运行线程数 < corePoolSize 直接新建核心线程执行；否则尝试入队；入队失败且线程数 < maximumPoolSize 则新建非核心线程；仍失败执行拒绝策略。注意顺序是「先入队再扩容」，与直觉的「先扩容再入队」相反。实践中禁止用 Executors 快捷方法：newFixedThreadPool 与 newSingleThreadExecutor 用无界队列可能堆积 OOM，newCachedThreadPool 最大线程数为 Integer.MAX_VALUE 可能创建海量线程；应手动 new ThreadPoolExecutor 并按任务类型定参数——CPU 密集取 N+1，IO 密集取 2N 左右并结合压测调整。', cs:'订单导出服务曾用 newFixedThreadPool(10)，大促期间队列无限堆积导致内存告警；改为有界队列+CallerRunsPolicy 后，堆积转为上游限速，服务恢复稳定。', code:'```java\nimport java.util.concurrent.ArrayBlockingQueue;\nimport java.util.concurrent.ThreadPoolExecutor;\nimport java.util.concurrent.TimeUnit;\nimport java.util.concurrent.atomic.AtomicInteger;\n\n/** 先入队再扩容演示：core=2, queue=2, max=4（JDK 17 编译运行验证） */\npublic class ThreadPoolDemo {\n    public static void main(String[] args) {\n        AtomicInteger seq = new AtomicInteger(1);\n        ThreadPoolExecutor pool = new ThreadPoolExecutor(\n                2, 4, 60, TimeUnit.SECONDS,\n                new ArrayBlockingQueue<>(2),\n                r -> new Thread(r, "demo-" + seq.getAndIncrement()),\n                new ThreadPoolExecutor.CallerRunsPolicy());\n        for (int i = 1; i <= 6; i++) {\n            final int id = i;\n            pool.execute(() -> {\n                System.out.println(Thread.currentThread().getName() + " run " + id);\n                try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }\n            });\n        }\n        pool.shutdown();\n    }\n}\n```', pit:'误区：以为队列满才扩容到 max（实际是先尝试入队，队满才扩）；把七个参数数漏 unit（时间单位）；认为 CallerRunsPolicy 一定安全（会拖慢调用线程，Web 场景可能反压到 Tomcat 线程池）；生产用 Executors 默认工厂导致线程名全是 pool-1-thread-N 无法排查。', fu:'如何让核心线程也能被回收？ | allowCoreThreadTimeOut(true)。\n如何优雅关闭线程池？ | shutdown 停止接收并等待完成，配合 awaitTermination，超时再 shutdownNow 中断。', ver:'线程池机制自 JDK 5 引入后长期稳定；JDK 21 引入虚拟线程（Project Loom），IO 密集型场景可用虚拟线程替代大容量线程池，但 CPU 密集仍适用传统线程池。', ent:'阿里巴巴,字节跳动', tags:'线程池,拒绝策略', rel:'aqs-cas,threadlocal' },
  'j-hashmap': { title:'HashMap 在 JDK 7 和 JDK 8 中的实现有什么区别？', quick:'JDK 7 是数组+链表、头插法，扩容需重散列且并发扩容可能成环；JDK 8 改为数组+链表+红黑树，链表长度≥8 且数组长度≥64 才树化，改用尾插法，扩容按高低位拆分，减少了重散列开销。', deep:'JDK 7 采用数组+链表，插入链表头部，并发扩容时两个线程同时迁移可能形成环形链表，导致后续 get 死循环。JDK 8 引入三点变化：一是节点结构增加红黑树，单个桶冲突加剧（链表长度≥8 且 table 长度≥64）时树化，最坏查询从 O(n) 降为 O(logn)，树节点数≤6 时退化回链表；二是插入改为尾插法，保持原有顺序，杜绝并发扩容成环问题；三是扩容按 oldCap 位运算判断高低位，把链表拆成 lo/hi 两条，无需逐个重新计算 hash。需要注意：HashMap 本身仍非线程安全，JDK 8 只是消除了死循环这一种并发故障形态，数据覆盖丢失风险依然存在，并发场景应使用 ConcurrentHashMap。', cs:'本地缓存改造时曾用 HashMap 做简易缓存，压测中出现偶发数据丢失，排查发现是并发 put 覆盖；最终替换为 ConcurrentHashMap 并对热点 key 单独设置了过期策略。', code:'```java\nimport java.util.HashMap;\nimport java.util.Map;\n\n/** JDK 8 HashMap：扰动寻址 + key 不可变性演示（JDK 17 编译运行验证） */\npublic class HashMapDemo {\n    static int spread(int h) { return h ^ (h >>> 16); }\n    static int bucket(int hash, int cap) { return spread(hash) & (cap - 1); }\n    static class MutableKey {\n        int id;\n        MutableKey(int id) { this.id = id; }\n        @Override public int hashCode() { return id; }\n        @Override public boolean equals(Object o) { return o instanceof MutableKey k && k.id == id; }\n    }\n    public static void main(String[] args) {\n        // 若无扰动两值低 4 位均为 1，都会落 1 号桶\n        System.out.println(bucket(0x0001_0001, 16)); // 0\n        System.out.println(bucket(0x0002_0001, 16)); // 3\n        Map<MutableKey, String> map = new HashMap<>();\n        MutableKey key = new MutableKey(1);\n        map.put(key, "v");\n        key.id = 18;\n        System.out.println(map.get(key));               // null\n        System.out.println(map.get(new MutableKey(1))); // null\n    }\n}\n```', pit:'常见误区：认为 JDK 8 解决了 HashMap 的线程安全问题（只消除了成环死循环，put 覆盖丢数据仍在）；把树化阈值 8 说成「数组长度 8」；混淆树化前提（链表≥8 且 table≥64，否则优先扩容而非树化）；忽略 key 不可变性约定。', fu:'为什么树化阈值选 8，退化阈值是 6？ | 泊松分布下单桶 8 个节点概率约亿分之六，8 是防极端的兜底；6 加缓冲避免频繁树化/退化抖动。\nConcurrentHashMap 在 JDK 8 里怎么保证并发安全？ | CAS+synchronized 锁单个桶头节点，替代 JDK 7 的分段锁。', ver:'JDK 7：数组+链表、头插、扩容重算 hash；JDK 8：红黑树、尾插、高低位拆分扩容。HashMap 从未支持并发，两版本都需外部同步。', ent:'阿里巴巴', tags:'红黑树,扩容', rel:'concurrent-hashmap,list-set' },
  'j-g1': { title:'G1 收集器的混合回收是怎么触发的？', quick:'老年代占用达到 IHOP（默认 45%）触发并发标记；标记完成后进入混合回收，每次挑选部分高垃圾占比的老年代 Region 与年轻代一起回收；并发标记期间分配过快会退化 FullGC 兜底。', deep:'G1 把堆划成等大 Region。触发链：IHOP 到达 → 并发标记（initial mark 搭车 YoungGC → concurrent marking → remark → cleanup）→ 混合回收按 Region 回收价值排序分轮回收（G1MixedGCCountTarget 控制轮数，G1HeapWastePercent 决定停止线）。to-space exhausted / humongous 分配失败会退化 FullGC。大对象超过 Region 一半直接进 humongous 区，是提前触发并发标记的常见元凶。', cs:'压测出现周期性 2 秒停顿，定位 to-space exhausted：大批 byte[] 直接进 humongous；调大 Region 并池化后消失。', code:'```bash\n-XX:+UseG1GC -XX:MaxGCPauseMillis=200\n-XX:InitiatingHeapOccupancyPercent=45 -XX:G1HeapRegionSize=32m\n```', pit:'把 MaxGCPauseMillis 设过小导致频繁 GC；认为 IHOP 直接触发 Mixed（触发的是并发标记）；忽略 humongous 大对象影响。', fu:'G1 和 CMS 的本质区别 | Region 化 + 可预测停顿 vs 分代并发标记\nto-space exhausted 是什么 | 晋升空间耗尽退化 FullGC', ver:'JDK 9 起 G1 默认；JDK 10 FullGC 并行化；CMS 在 JDK 14 移除。', ent:'—', tags:'G1,GC', rel:'memory-areas,tuning-troubleshooting' },
  'j-volatile': { title:'volatile 能保证原子性吗？结合 JMM 说说它的两个语义。', quick:'不能。volatile 只保证可见性与有序性：写立即刷回主存并使其他核心缓存行失效，内存屏障禁止重排；count++ 这类复合操作仍会被交错，需 AtomicLong 或锁。', deep:'JMM 规定线程操作工作内存副本。volatile 写：lock 前缀指令写回主存并基于 MESI 使其他缓存行失效；编译器插入 StoreLoad 等屏障保证 happens-before。原子性缺口：i++ 是读-改-写三步，两线程各自读到旧值写回会丢更新，计数要用 AtomicInteger（CAS）或 synchronized。', cs:'开关位用 volatile 正确；计数器误用 volatile 压测统计偏少，改 LongAdder。', code:'```java\nprivate static volatile boolean running = true; // 可见性 OK\nprivate static final AtomicInteger safe = new AtomicInteger(); // 原子计数\n```', pit:'把 volatile 当万能同步（无原子性无互斥）；说「变量在主存不在缓存」这种模糊表述。', fu:'double/long 为什么要 volatile | 64 位读写字撕裂\nCAS 的 ABA 问题 | 版本号 AtomicStampedReference', ver:'JSR-133（Java 5）强化 volatile 与 happens-before；JDK 9 VarHandle 提供更细内存序。', ent:'字节跳动', tags:'JMM,可见性', rel:'aqs-cas,synchronized-lock' },
  'j-redis3p': { title:'Redis 缓存穿透、击穿、雪崩的区别与应对方案？', quick:'穿透：查不存在的数据缓存永不命中——布隆过滤器/空值缓存；击穿：单热点 key 过期瞬间并发打库——互斥重建或逻辑过期；雪崩：大量 key 同时过期或宕机——TTL 随机抖动、多级缓存、高可用与限流降级。', deep:'三者都是缓存失效把压力传导到数据库，成因不同。穿透用参数校验+布隆过滤器+空值短 TTL。击穿用互斥锁只放一个线程重建，或逻辑过期异步刷新。雪崩用 TTL 加随机抖动错峰、热点永续异步更新、主从+哨兵集群、限流熔断降级兜底、多级缓存。', cs:'秒杀倒计时 key 同一分钟批量到期引发雪崩式回源，TTL 加随机并前置本地缓存后 DB 峰值降一个数量级。', code:'```java\nif (redis.setnx(lockKey, "1", 10, SECONDS)) { val = loadDb(key); }\n```', pit:'把击穿说成很多 key（那是雪崩）；空值缓存不设短 TTL；布隆过滤器当精确判断。', fu:'布隆过滤器为什么误判 | 哈希位重叠，只会误放行\n缓存与 DB 一致性 | 先更新库再删缓存+延迟双删', ver:'Redis 4.0 提供 LFU 淘汰；7.0 Function 替代部分 Lua 场景。', ent:'美团', tags:'缓存', rel:'redis-datatypes,distributed-lock-cluster' },
  'j-tx': { title:'哪些场景会导致 Spring 事务失效？', quick:'自调用绕过代理、方法非 public、异常被吞、检查型异常未配 rollbackFor、类不受 Spring 管理、多线程调用、传播行为误配、存储引擎不支持事务。', deep:'事务基于 AOP 代理，失效根因围绕「没走代理」或「没触发回滚」：this 自调用、final/private 方法、默认只回滚 RuntimeException、catch 不重抛、new 出来的对象、子线程拿不到事务上下文、传播行为配错、MyISAM 引擎。定位：开 TRACE 日志看 Creating new transaction。', cs:'账务冲正接口自调用事务失效造成半提交；拆独立事务 Service 后平账。', code:'```java\n@Transactional(rollbackFor = Exception.class)\npublic void transfer(Long from, Long to, long amt) { }\n```', pit:'以为加注解就有事务（必须走代理）；只写 @Transactional 不管 rollbackFor；事务里发 RPC 拖长连接。', fu:'REQUIRES_NEW 场景 | 主流程回滚不影响子操作\n事务里发 MQ | afterCommit 或本地消息表', ver:'Spring 6 / Boot 3 默认禁用循环依赖；@PostConstruct 归 Jakarta 包。', ent:'美团', tags:'事务', rel:'bean-lifecycle,ioc-aop' },
  'f-reactivity': { title:'Vue 3 的响应式系统是怎么实现的？和 Vue 2 的 Object.defineProperty 相比有什么区别？', quick:'Vue 3 用 Proxy 代理整个对象，在 get 里收集依赖、set 里触发更新，天然支持新增/删除属性、数组索引和 length，还有 Map/Set；Vue 2 靠 defineProperty 递归劫持已有属性，需要 $set、数组方法重写等补丁，且初始化时全量递归，大对象开销大。', deep:'Vue 3 响应式核心是 reactive() 基于 Proxy 的 track/trigger 机制：读取属性时 track 把当前生效的 effect（组件渲染或 computed）登记进 targetMap（按对象→属性组织的依赖桶），写入时 trigger 取出依赖执行。ref 用于原始值包装，访问 .value 时完成依赖收集。与 Vue 2 的差异：① 拦截能力——defineProperty 无法感知属性新增/删除与数组直接索引赋值，Vue 2 被迫提供 $set/$delete 并重写七个数组方法（push/pop/shift/unshift/splice/sort/reverse）；Proxy 的 trap 机制覆盖属性增删、数组索引与 length 等全部拦截场景（Vue 3 按需使用其中若干）；② 时机——Vue 2 初始化递归劫持整棵数据树，Vue 3 Proxy 是惰性代理，访问到才转换深层对象，初始化更快；③ 原生支持 Map/Set；④ effect 调度与依赖清理更精确，配合组件级更新减少无谓渲染。边界：解构 reactive 对象会失去响应性（需 toRefs）；Proxy 无法代理原始值，故有 ref；Vue 2 的「运行期新增属性视图不更新」问题在 Vue 3 中天然不存在。', cs:'迁移一个 Vue 2 列表页到 Vue 3 时，原先大量 $set 都可以删掉，直接对数组元素整体赋值即触发更新，代码可读性明显提升。', code:'```js\nimport { reactive, watchEffect } from \'vue\'\nconst state = reactive({ list: [] })\nstate.list[0] = { id: 1 }        // Vue 3 直接生效；Vue 2 需 $set\nstate.list.length = 0            // 同样可被侦测\nstate.extra = \'new\'              // 新增属性无需 $set\nwatchEffect(() => console.log(state.extra))\n```', pit:'误区：认为 Proxy 有性能陷阱所以 Vue 3 更慢（惰性代理通常更快）；reactive 解构后仍保持响应（实际会断开，需 toRefs）；混淆 ref 与 shallowRef 的深层追踪行为。', fu:'ref 和 reactive 怎么选？ | 单值/需要整体替换用 ref，对象聚合状态用 reactive；组合式函数返回用 toRefs 解构。\nwatch 和 watchEffect 的区别？ | watch 显式指定依赖可拿到旧值；watchEffect 自动收集依赖，立即执行一次。', ver:'Vue 2：defineProperty + $set + 数组方法重写；Vue 3（3.0+）：Proxy + track/trigger；Vue 3.4 重构了响应式系统（更高效的依赖触发与 computed 实现），3.5 引入 onWatcherCleanup 等细节 API。', ent:'字节跳动,阿里巴巴', tags:'Proxy,响应式', rel:'composition-api,component-communicate' },
  'f-eventloop': { title:'说说浏览器的事件循环机制，宏任务和微任务的区别是什么？', quick:'JS 单线程，事件循环每轮：取出一个宏任务（setTimeout、I/O、事件回调等）执行 → 清空整个微任务队列（Promise.then、queueMicrotask、MutationObserver）→ 必要时执行渲染。微任务优先级更高，在同一轮全部清空后才可能发生 UI 更新。', deep:'执行模型：调用栈执行同步代码；异步回调按类型入队。宏任务队列每轮只取一个，微任务队列每轮必须清空，因此 Promise.then 的回调总在下一个宏任务之前执行。渲染时机位于微任务清空之后、下一个宏任务之前，浏览器按帧调度（requestAnimationFrame 在渲染前调用），所以连续的微任务会阻塞绘制——无限递归的 Promise 链会让页面卡死而 setTimeout 链不会。常见时序题套路：同步代码 → 微任务（按入队先后执行，Promise.then、queueMicrotask 与 MutationObserver 共用同一条微任务队列，无类型间优先级）→ 宏任务（setTimeout/setInterval、I/O、UI 事件；setImmediate 仅 Node）。async/await 是语法糖：await 之后的代码等价于 promise.then。Vue 的 nextTick 优先微任务，这就是「改数据后 nextTick 里能拿到更新后 DOM」的原理。Node 环境差异：Node 11+ 与浏览器趋同（每个宏任务后清微任务），此前是阶段间清空；process.nextTick 优先级高于 Promise 微任务。', cs:'排查过一个「动画卡顿」问题：滚动监听里用 Promise 链做无限节流，微任务连续执行挤掉了渲染帧，改成 requestAnimationFrame 后恢复 60fps。', code:'```js\nconsole.log(\'1\')\nsetTimeout(() => console.log(\'2\'))          // 宏任务\nPromise.resolve().then(() => console.log(\'3\')) // 微任务\nqueueMicrotask(() => console.log(\'4\'))        // 微任务\nconsole.log(\'5\')\n// 输出：1 5 3 4 2\n```', pit:'误区：认为 setTimeout(fn,0) 先于 Promise.then（相反）；把渲染算作微任务（渲染是独立阶段，且每轮循环未必渲染）；忽略 MutationObserver 属微任务；把 Node 主模块里 setImmediate 与 setTimeout(0) 的先后当成确定值（实际不确定，仅在 I/O 回调内 setImmediate 恒先）。', fu:'为什么 nextTick 能在 DOM 更新后执行？ | Vue 把更新刷新函数放进微任务队列，nextTick 回调排在其后。\nNode 里 setImmediate 和 setTimeout(0) 谁先执行？ | 没有确定答案：主模块（非 I/O 回调）里二者顺序不确定，受进程启动到进入事件循环的耗时影响；只有在 I/O 回调内调用时 setImmediate 才恒先于 setTimeout(0)。', ver:'HTML 规范把任务分为 task 与 microtask（早年的「宏任务」是习惯叫法）；Node 11 起微任务时机与浏览器一致，Node 15 起 unhandled rejection 直接导致进程退出。', ent:'字节跳动', tags:'事件循环,微任务', rel:'es6-features,browser-render' }
};
function loadEditorContent(row) {
  var c = row.content ? EDITOR_CONTENT[row.content] : null;
  if (c) { return JSON.parse(JSON.stringify(c)); }
  return { title: row.title, quick: '（演示占位）30 秒口头速答：本题的主干结论先复述一遍，控制在 30~200 字之间（R04 红线）。', deep: '（演示占位）深度解析：原理层展开——机制、流程、为什么这样设计；不少于 300 字（R04 红线）。此内容为通用模板，编辑后实时预览与机检将同步更新。', cs: '', code: '```java\n// 演示占位：Java 岗位代码示例必须带语言围栏（R08）\n```', pit: '', fu: '面试官可能的追问 | 应对要点一句话', ver: '', ent: row.ent === '—' ? '' : row.ent.replace(/ \/ /g, ','), tags: '', rel: '' };
}

/* ================= 质检问题（07 §5：库内待处理均为警告/提示级） ================= */
var QC_ISSUES = [
  { id:118, sev:2, rule:'R07 版本断言', qid:479, q:'G1 收集器的混合回收是怎么触发的？', sum:'正文命中版本动作断言「JDK 10 移除 CMS」类表述，versionDiff 与事实需人工复核', batch:'#40', st:0 },
  { id:116, sev:2, rule:'R09 近似重复', qid:475, q:'volatile 能保证原子性吗？…', sum:'与 #392「volatile 与指令重排」标题归一化相似度 0.91 → 人工确认合并或保留', batch:'#42', st:0 },
  { id:115, sev:2, rule:'R05 高频白名单', qid:469, q:'设计一个秒杀系统，你会怎么考虑？', sum:'frequency=1 但 knowledgeSlug（scenario-design）∉ 白名单 → 已自动降为常考入库', batch:'#42', st:0 },
  { id:114, sev:2, rule:'R12 改写走样', qid:472, q:'哪些场景会导致 Spring 事务失效？', sum:'update 通道：deepAnalysis 较原值下降 42% 且归一化字数 <300 → 建议恢复深度内容', batch:'#41', st:0 },
  { id:113, sev:2, rule:'R14 Markdown 规范', qid:460, q:'XSS 与 CSRF 的攻击原理和防御方案？', sum:'pitfalls 表格列数不一致（3 列 vs 2 列）→ 修正表格结构', batch:'#41', st:0 },
  { id:112, sev:1, rule:'R13 分布校验', qid:null, q:'（批次级 · question_id NULL）', sum:'批次 #42 Java 并发分类占比偏差 +12%（>±10%）→ 提示下批次再平衡', batch:'#42', st:0 }
];

/* ================= 导入模拟（07 §3：dry-run / 正式增量 upsert 三态） ================= */
var IMPORT_FILE = {
  name:'java-concurrent-b5.json', pos:'Java', total:14,
  entries: [
    { no:1, title:'AQS 的独占模式获取与释放流程？', act:'insert' },
    { no:2, title:'CAS 的底层实现与 ABA 问题？', act:'insert' },
    { no:3, title:'Condition 等待队列与 AQS 的关系？', act:'insert' },
    { no:4, title:'读写锁 ReentrantReadWriteLock 的锁降级？', act:'insert' },
    { no:5, title:'Semaphore 许可的公平与非公平获取？', act:'insert' },
    { no:6, title:'synchronized 的锁升级过程是怎样的？', act:'update', note:'内容哈希变化 → 覆盖正文保留互动数据' },
    { no:7, title:'ConcurrentHashMap 在 JDK 8 里是怎么保证并发安全的？', act:'update', note:'内容哈希变化 → 更新深度解析' },
    { no:8, title:'ThreadLocal 为什么会内存泄漏？正确用法是什么？', act:'update', note:'补充 TransmittableThreadLocal' },
    { no:9, title:'线程池的核心参数有哪些？提交一个任务后的执行流程是怎样的？', act:'update', note:'代码示例追加 ThreadPoolDemo' },
    { no:10, title:'volatile 能保证原子性吗？结合 JMM 说说它的两个语义。', act:'update', note:'补充 JSR-133 背景' },
    { no:11, title:'什么是伪共享？缓存行填充如何解决？', act:'update', note:'补充 @Contended 生效条件' },
    { no:12, title:'线程池的核心参数有哪些？提交一个任务后的执行流程是怎样的？', act:'skip', note:'内容哈希一致 → 跳过（幂等）' },
    { no:13, title:'（新条目）锁策略选择题', act:'error', rule:'R11', msg:'enterpriseTags「鹅厂」不在 tag 表（type=enterprise）→ 拒绝该条，改「腾讯」后重导' },
    { no:14, title:'（新条目）性能优化题', act:'error', rule:'R02', msg:'quickAnswer 命中密钥形态模式 → 拒绝该条；已按脱敏红线要求改写' }
  ]
};
var IMPORT_BATCHES = [
  { no:42, file:'java-concurrent-b3.json', pos:'Java', total:120, ins:86, upd:31, skip:3, err:0, mode:'正式', st:'完成', at:'12-26 14:02' },
  { no:41, file:'java-spring-b4-preview.json', pos:'Java', total:65, ins:65, upd:0, skip:0, err:0, mode:'预检', st:'完成', at:'12-26 10:11' },
  { no:40, file:'java-jvm-mysql-b3.json', pos:'Java', total:90, ins:54, upd:30, skip:2, err:4, mode:'正式', st:'完成', at:'12-25 16:40' }
];

/* ================= 用户 / 路线 / 试卷 / 审计数据 ================= */
var ADMIN_USERS = [
  { id:1, name:'admin', nick:'管理员', role:'ADMIN', st:1, wx:'—', last:'12-27 09:12', reg:'2026-11-02' },
  { id:12, name:'xiaozhang', nick:'小张', role:'USER', st:1, wx:'已绑定', last:'12-27 08:40', reg:'2026-11-20' },
  { id:15, name:'dev01', nick:'dev01', role:'USER', st:0, wx:'—', last:'12-10', reg:'2026-12-01' },
  { id:20, name:'fe_dev02', nick:'前端-小王', role:'USER', st:1, wx:'已绑定', last:'12-26 21:33', reg:'2026-12-05' },
  { id:21, name:'qa_03', nick:'测试-小李', role:'USER', st:1, wx:'—', last:'12-25 11:02', reg:'2026-12-08' }
];
var ADMIN_ROUTES = [
  { name:'Java 后端校招冲刺路线', type:'路线 · 4 阶段', pos:'Java', n:'11 题', learners:203, st:'on', stages:'Java 基础与集合 → 并发编程 → JVM 与 MySQL → Redis 与缓存' },
  { name:'并发专项突破', type:'路线 · 3 阶段', pos:'Java', n:'5 题', learners:88, st:'on', stages:'JMM 与可见性 → 锁与并发容器 → 线程池实战' },
  { name:'前端面试精选', type:'路线 · 3 阶段', pos:'前端', n:'7 题', learners:47, st:'on', stages:'JS 核心 → Vue 3 → 浏览器与网络' },
  { name:'场景设计：秒杀 / 短链 2 题', type:'题单', pos:'Java', n:'2 题', learners:64, st:'draft', stages:'—' }
];
var ADMIN_EXAMS = [
  { name:'Java 综合摸底卷 A', pos:'Java', mode:'CUSTOM', cfg:'并发×2·中等 / 集合×1 / MySQL×2 / Redis×1', n:'6 / 45min', sessions:34, avg:72.4, st:'on' },
  { name:'并发专项冲刺卷', pos:'Java', mode:'RANDOM', cfg:'并发全分类 · 困难优先', n:'4 / 30min', sessions:21, avg:65.0, st:'on' },
  { name:'前端精选摸底卷', pos:'前端', mode:'RANDOM', cfg:'前端 6 分类 · 混合难度', n:'6 / 45min', sessions:0, avg:'—', st:'draft' }
];
var AUDIT_LOGS = [
  { at:'12-26 14:02', who:'admin', svc:'svc-bank', act:'IMPORT', tgt:'batch #42', det:'{inserted:86, updated:31, skipped:3}' },
  { at:'12-26 13:48', who:'admin', svc:'svc-bank', act:'QUESTION_UPDATE', tgt:'question #479', det:'{field:deepAnalysis}' },
  { at:'12-25 09:30', who:'admin', svc:'svc-user', act:'USER_DISABLE', tgt:'user #15', det:'{reason:测试账号}' },
  { at:'12-24 17:22', who:'admin', svc:'svc-ai', act:'CONFIG_UPDATE', tgt:'ai.interview.daily-limit', det:'{3→3}' }
];

/* ================= 基础 / 路由 ================= */
var ADMIN_VIEWS = ['dashboard','questions','editor','import','qc','taxonomy','routesmgmt','exams','users','settings','audit','monitor'];
var currentAdminRoute = 'dashboard';
var filterPendingImport = false, filterDraftQuestions = false;
function go(r, opts) {
  if (ADMIN_VIEWS.indexOf(r) < 0) { r = 'dashboard'; }
  currentAdminRoute = r;
  var targetHash = '#/' + r;
  if (location.hash !== targetHash) { location.hash = targetHash; }
  ADMIN_VIEWS.forEach(function (v) {
    var el = document.getElementById('a-' + v);
    if (el) { el.style.display = (v === r ? 'block' : 'none'); }
  });
  document.querySelectorAll('.sidenav a').forEach(function (a) {
    a.classList.toggle('active', a.getAttribute('data-r') === r);
  });
  var side = document.getElementById('side');
  if (side) { side.classList.remove('open'); }
  filterPendingImport = false; filterDraftQuestions = false;
  if (opts && opts.qfilter) { filterPendingImport = true; }
  if (opts && opts.draft) { filterDraftQuestions = true; }
  if (r === 'dashboard') { renderDashboard(); }
  if (r === 'questions') { renderQuestions(); }
  if (r === 'editor') { if (opts && opts.id) { editorOpen(opts.id); } else if (!editorRow) { editorOpen(481); } }
  if (r === 'import') { renderImport(); }
  if (r === 'qc') { renderQc(); }
  if (r === 'taxonomy') { renderTaxonomy(); }
  if (r === 'routesmgmt') { renderRoutesMgmt(); }
  if (r === 'exams') { renderExams(); }
  if (r === 'users') { renderUsers(); }
  if (r === 'audit') { renderAudit(); }
  window.scrollTo(0, 0);
}
window.addEventListener('hashchange', function () {
  var r = location.hash.replace(/^#\//, '').split('?')[0] || 'dashboard';
  if (r !== currentAdminRoute && ADMIN_VIEWS.indexOf(r) >= 0) { go(r); }
});
window.onThemeChange = function () {
  if (currentAdminRoute === 'dashboard') { renderDashTrend(); }
};
function toast(m) {
  var t = document.getElementById('tip');
  t.style.display = 'block'; t.textContent = m;
  clearTimeout(window.__tt); window.__tt = setTimeout(function () { t.style.display = 'none'; }, 1800);
}
function esc(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}
function audit(act, tgt, det) {
  var d = new Date();
  AUDIT_LOGS.unshift({ at:pad2(d.getMonth()+1) + '-' + pad2(d.getDate()) + ' ' + pad2(d.getHours()) + ':' + pad2(d.getMinutes()),
    who:'admin', svc:'svc-admin', act:act, tgt:tgt, det:det });
}
function pad2(n) { return (n < 10 ? '0' : '') + n; }

/* ================= 驾驶舱（A1，待办真实跳转） ================= */
function qcPending() { return QC_ISSUES.filter(function (i) { return i.st === 0; }).length; }
function qcWarn() { return QC_ISSUES.filter(function (i) { return i.st === 0 && i.sev === 2; }).length; }
function qcHint() { return QC_ISSUES.filter(function (i) { return i.st === 0 && i.sev === 1; }).length; }
function draftCount() { return ADMIN_QS.filter(function (q) { return q.st === 'draft'; }).length; }
function renderDashboard() {
  document.getElementById('qcTile').textContent = qcPending();
  document.getElementById('qcTileD').textContent = '警告 ' + qcWarn() + ' · 提示 ' + qcHint();
  document.getElementById('qcBadge').textContent = qcPending();
  document.getElementById('qcBadge').style.display = qcPending() ? 'inline-grid' : 'none';
  document.getElementById('todoQc').innerHTML =
    '<span class="tag tag-warning">' + qcPending() + '</span><span class="flex1">质检待处理（R05 / R07 / R09 / R12 / R13 / R14）</span>' +
    '<button class="btn btn-sm" onclick="go(\'qc\')">处理</button>';
  document.getElementById('todoDraft').innerHTML =
    '<span class="tag">' + draftCount() + '</span><span class="flex1">草稿题待发布（演示行）</span>' +
    '<button class="btn btn-sm" onclick="go(\'questions\',{draft:true})">查看</button>';
  renderDashTrend();
}
/* 三系列趋势（03 §6.3：slot 固定顺序 · ≤3 全对比 · 端点直接标注） */
function cssv(n) { return getComputedStyle(document.documentElement).getPropertyValue(n).trim(); }
function renderDashTrend() {
  var box = document.getElementById('dashTrend');
  if (!box) { return; }
  var days = 30, s = [[], [], []], i, k;
  for (i = 0; i < days; i++) {
    var r1 = Math.abs(Math.sin(i * .6 + 2)), r2 = Math.abs(Math.cos(i * .4 + 1)), r3 = Math.abs(Math.sin(i * .5 + .4));
    s[0].push(Math.round(1 + 2 * r1)); s[1].push(Math.round(2 + 3 * r2)); s[2].push(Math.round(4 + 5 * r3));
  }
  var W = 680, H = 230, pad = { l: 36, r: 96, t: 14, b: 26 }, max = 16;
  function x(idx) { return pad.l + idx * (W - pad.l - pad.r) / (days - 1); }
  function y(v) { return H - pad.b - v * (H - pad.t - pad.b) / max; }
  var g = '';
  for (k = 0; k <= 4; k++) {
    var gy = y(max / 4 * k);
    g += '<line x1="' + pad.l + '" y1="' + gy + '" x2="' + (W - pad.r) + '" y2="' + gy + '" stroke="' + cssv('--lab-chart-grid') + '"/>' +
      '<text x="' + (pad.l - 6) + '" y="' + (gy + 4) + '" text-anchor="end" style="font-size:11px;fill:' + cssv('--lab-text-3') + '">' + Math.round(max / 4 * k) + '</text>';
  }
  var names = ['新用户', '新题目', 'AI 调用'];
  var paths = '', ends = '';
  s.forEach(function (a, si) {
    var c = cssv('--lab-chart-' + (si + 1));
    paths += '<path d="' + a.map(function (v, idx) { return (idx ? 'L' : 'M') + x(idx) + ',' + y(v); }).join('') + '" fill="none" stroke="' + c + '" stroke-width="2" stroke-linejoin="round"/>';
    ends += '<circle cx="' + x(days - 1) + '" cy="' + y(a[days - 1]) + '" r="4" fill="' + c + '"/>' +
      '<text x="' + (x(days - 1) + 8) + '" y="' + (y(a[days - 1]) + 4) + '" style="font-size:12px;font-weight:600;fill:' + cssv('--lab-text-1') + '">' + names[si] + ' ' + a[days - 1] + '</text>';
  });
  box.innerHTML = '<svg width="100%" viewBox="0 0 ' + W + ' ' + H + '" style="display:block">' + g + paths + ends +
    '<line class="jc-cross" x1="0" y1="' + pad.t + '" x2="0" y2="' + (H - pad.b) + '" stroke="' + cssv('--lab-chart-axis') + '" stroke-dasharray="3 3" style="display:none"/></svg>';
  var el = box.querySelector('svg'), cross = box.querySelector('.jc-cross');
  var tip = document.getElementById('tip');
  function tipShow(html, cx, cy) {
    tip.innerHTML = html; tip.style.display = 'block';
    tip.style.left = Math.min(cx + 14, innerWidth - tip.offsetWidth - 10) + 'px';
    tip.style.top = Math.min(cy + 14, innerHeight - tip.offsetHeight - 10) + 'px';
  }
  function tipHide() { tip.style.display = 'none'; }
  el.addEventListener('mousemove', function (e) {
    var r = el.getBoundingClientRect(), sx = W / r.width;
    var idx = Math.max(0, Math.min(days - 1, Math.round(((e.clientX - r.left) * sx - pad.l) / ((W - pad.l - pad.r) / (days - 1)))));
    cross.setAttribute('x1', x(idx)); cross.setAttribute('x2', x(idx)); cross.style.display = 'block';
    tipShow('<div class="tt-title">近 30 天 · 第 ' + (idx + 1) + ' 日</div>' +
      s.map(function (a, si) {
        return '<div class="tt-row"><span class="dot" style="background:' + cssv('--lab-chart-' + (si + 1)) + '"></span>' + names[si] + '<span class="tt-val">' + a[idx] + '</span></div>';
      }).join(''), e.clientX, e.clientY);
  });
  el.addEventListener('mouseleave', function () { cross.style.display = 'none'; tipHide(); });
}

/* ================= 题目管理（A2：筛选 + 状态流转 + 增删改） ================= */
var qFilter = { kw:'', pos:'', cat:'', st:'', qc:'', page:1 };
function setQ(key, val) {
  if (key === 'st') { filterDraftQuestions = false; }
  qFilter[key] = val; qFilter.page = 1; renderQuestions();
}
function qKw(v) { qFilter.kw = v.trim(); qFilter.page = 1; renderQuestions(); }
function adminQFiltered() {
  var kw = qFilter.kw.toLowerCase();
  return ADMIN_QS.filter(function (q) {
    if (filterDraftQuestions && q.st !== 'draft') { return false; }
    if (qFilter.pos && q.pos !== qFilter.pos) { return false; }
    if (qFilter.cat && q.cat !== qFilter.cat) { return false; }
    if (qFilter.st && q.st !== qFilter.st) { return false; }
    if (qFilter.qc && q.qc !== qFilter.qc) { return false; }
    if (kw && (q.title + ' #' + q.id).toLowerCase().indexOf(kw) < 0) { return false; }
    return true;
  });
}
function renderQuestions() {
  if (filterDraftQuestions) { qFilter.st = 'draft'; }
  var catOpts = '';
  var cats = qFilter.pos ? ADMIN_CAT[qFilter.pos] : null;
  if (cats) {
    Object.keys(cats).forEach(function (slug) {
      catOpts += '<option value="' + slug + '"' + (qFilter.cat === slug ? ' selected' : '') + '>' + cats[slug] + '</option>';
    });
  } else { qFilter.cat = ''; }
  document.getElementById('qCatSel').innerHTML = '<option value="">全部分类</option>' + catOpts;
  var list = adminQFiltered();
  var pages = Math.max(1, Math.ceil(list.length / 8));
  if (qFilter.page > pages) { qFilter.page = pages; }
  var slice = list.slice((qFilter.page - 1) * 8, qFilter.page * 8);
  var qcTag = { pass:'<span class="tag tag-success">通过</span>', issue:'<span class="tag tag-danger">有问题</span>', pending:'<span class="tag">待检</span>' };
  var stTag = { on:'<span class="tag tag-success">上架</span>', draft:'<span class="tag tag-warning">草稿</span>', off:'<span class="tag">下架</span>' };
  document.getElementById('qRows').innerHTML = slice.map(function (q) {
    var ops = '<a onclick="editorOpen(' + q.id + ');go(\'editor\')">编辑</a>';
    if (q.st === 'on') { ops += ' · <a onclick="qToggle(' + q.id + ')">下架</a>'; }
    else { ops += ' · <a onclick="qToggle(' + q.id + ')">' + (q.st === 'draft' ? '上架' : '恢复上架') + '</a>'; }
    if (q.st !== 'on') { ops += ' · <a style="color:var(--lab-danger)" onclick="qDel(' + q.id + ')">删除</a>'; }
    if (q.qc === 'issue') { ops += ' · <a onclick="go(\'qc\')">质检</a>'; }
    return '<tr><td>' + q.id + '</td><td class="truncate" style="max-width:300px" title="' + esc(q.title) + '">' + esc(q.title) + '</td>' +
      '<td class="small">' + (q.pos === 'java' ? 'Java' : '前端') + ' / ' + esc(ADMIN_CAT[q.pos][q.cat] || q.cat) + '</td>' +
      '<td>' + ['', '简单', '中等', '困难'][q.d] + '</td>' +
      '<td><span class="tag tag-freq' + q.f + '">' + ['', '高频', '常考', '拓展'][q.f] + '</span></td>' +
      '<td>' + qcTag[q.qc] + '</td><td>' + stTag[q.st] + '</td><td class="small muted">' + q.updated + '</td>' +
      '<td class="small" style="white-space:nowrap">' + ops + '</td></tr>';
  }).join('') || '<tr><td colspan="9" class="muted" style="text-align:center;padding:24px">无匹配题目</td></tr>';
  document.getElementById('qCount').textContent = '共 ' + list.length + ' 条（演示行 22 / 目录 800）';
  var pg = '<button class="btn btn-sm" ' + (qFilter.page > 1 ? 'onclick="qPage(' + (qFilter.page - 1) + ')"' : 'disabled') + '>‹</button>';
  for (var p = 1; p <= pages; p++) { pg += '<button class="btn btn-sm' + (p === qFilter.page ? ' btn-primary' : '') + '" onclick="qPage(' + p + ')">' + p + '</button>'; }
  pg += '<button class="btn btn-sm" ' + (qFilter.page < pages ? 'onclick="qPage(' + (qFilter.page + 1) + ')"' : 'disabled') + '>›</button>';
  document.getElementById('qPager').innerHTML = pg;
}
function qPage(p) { qFilter.page = p; renderQuestions(); }
function qToggle(id) {
  var q = ADMIN_QS.filter(function (x) { return x.id === id; })[0];
  if (q.st === 'on') {
    q.st = 'off'; q.updated = todayMd();
    audit('QUESTION_UPDATE', 'question #' + id, '{status:on→off}');
    toast('已下架 #' + id + '（用户端立即不可见，B3101 语义）');
  } else {
    if (q.qc === 'issue' || q.score < 80) { toast('上架门禁拦截（B1103）：需 qc_status=1 且 quality_score≥80，当前 ' + q.score + ' 分'); return; }
    var prevSt = q.st;
    q.st = 'on'; q.updated = todayMd();
    audit('QUESTION_UPDATE', 'question #' + id, '{status:' + prevSt + '→on}');
    toast('#' + id + ' 已上架（质检 ✓ · ' + q.score + ' 分 ≥ 80）');
  }
  renderQuestions(); renderDashboard();
}
function qDel(id) {
  var q = ADMIN_QS.filter(function (x) { return x.id === id; })[0];
  if (q.st === 'on') { toast('B4104 上架中的题目禁止删除，请先下架'); return; }
  ADMIN_QS = ADMIN_QS.filter(function (x) { return x.id !== id; });
  audit('QUESTION_DELETE', 'question #' + id, '{物理删除 · 下架/草稿态}');
  toast('#' + id + ' 已删除（仅草稿/下架态可删 · B4104 门禁演示见上架行）');
  renderQuestions(); renderDashboard();
}
function todayMd() { var d = new Date(); return pad2(d.getMonth() + 1) + '-' + pad2(d.getDate()); }

/* ================= 双栏编辑器（A3：加载真实 9 维样题 + 实时预览 + 实时机检） ================= */
var editorRow = null;
var editorData = null;
function editorNew() {
  /* 新建题目：以最高 id+1 建一条草稿行，编辑器加载 9 维空白模板（B14 手工建题语义） */
  var maxId = Math.max.apply(null, ADMIN_QS.map(function (q) { return q.id; }));
  var row = { id:maxId + 1, pos:'java', cat:'concurrent', title:'', d:2, f:2, st:'draft', qc:'pending', score:0, ent:'—', updated:todayMd(), content:'' };
  ADMIN_QS.unshift(row);
  audit('QUESTION_CREATE', 'question #' + row.id, '{新建草稿}');
  editorOpen(row.id);
  toast('已创建草稿 #' + row.id + '：填写后「保存并上架」走 B1103 门禁（必填缺失将拦截）');
  renderDashboard();
}
function editorOpen(id) {
  editorRow = ADMIN_QS.filter(function (q) { return q.id === id; })[0] || ADMIN_QS[0];
  editorData = loadEditorContent(editorRow);
  document.getElementById('edMetaLine').textContent = '#' + editorRow.id + ' · ' + (editorRow.pos === 'java' ? 'Java' : '前端') +
    ' / ' + (ADMIN_CAT[editorRow.pos][editorRow.cat] || editorRow.cat) + ' · 频度：' + ['', '高频', '常考', '拓展'][editorRow.f];
  ['title','quick','deep','cs','code','pit','fu','ver','ent','tags','rel'].forEach(function (k) {
    var el = document.getElementById('ed-' + k);
    if (el) { el.value = editorData[k] || ''; }
  });
  edRefresh();
}
function edRefresh() {
  ['title','quick','deep','cs','code','pit','fu','ver','ent','tags','rel'].forEach(function (k) {
    var el = document.getElementById('ed-' + k);
    if (el) { editorData[k] = el.value; }
  });
  /* 实时预览（用户端视角） */
  var q = editorData;
  var fuRows = (q.fu || '').split('\n').filter(function (l) { return l.trim(); });
  var pv = '<div class="qmeta" style="margin-bottom:var(--lab-space-2);display:flex;gap:6px;flex-wrap:wrap;align-items:center">' +
    '<span class="tag tag-brand">' + (editorRow.pos === 'java' ? 'Java' : '前端') + '</span>' +
    '<span class="diff d' + editorRow.d + '">' + '●'.repeat(editorRow.d) + ' ' + ['', '简单', '中等', '困难'][editorRow.d] + '</span>' +
    '<span class="tag tag-freq' + editorRow.f + '">' + ['', '高频', '常考', '拓展'][editorRow.f] + '</span>' +
    (q.ent || '').split(',').filter(Boolean).map(function (e) { return '<span class="tag">' + esc(e.trim()) + '</span>'; }).join('') + '</div>' +
    '<h3 style="margin-bottom:var(--lab-space-3)">' + esc(q.title || '（标题）') + '</h3>';
  function sec(name, body) { return body ? '<div class="pv-sec"><span class="dim-tag">' + name + '</span>' + body + '</div>' : ''; }
  var codeHtml = '';
  var m = /```([a-zA-Z]+)\n([\s\S]*?)```/.exec(q.code || '');
  if (q.code && q.code.trim()) {
    codeHtml = m
      ? '<div class="code-lang">```' + m[1] + '</div><pre class="codeblk" style="margin-top:6px">' + esc(m[2]) + '</pre>'
      : '<span class="tag tag-danger">代码块缺少语言围栏（R08 不通过）</span>';
  }
  pv += sec('② 面试速答', q.quick ? '<p class="small" style="color:var(--lab-text-2)">' + esc(q.quick) + '</p>' : '');
  pv += sec('③ 深度解析', q.deep ? '<p class="small" style="color:var(--lab-text-2)">' + esc(q.deep) + '</p>' : '');
  pv += sec('④ 实战案例', q.cs ? '<p class="small" style="color:var(--lab-text-2)">' + esc(q.cs) + '</p>' : '');
  pv += sec('⑤ 代码示例', codeHtml);
  pv += sec('⑥ 常见误区', q.pit ? '<p class="small" style="color:var(--lab-text-2)">' + esc(q.pit) + '</p>' : '');
  pv += sec('⑦ 面试官追问', fuRows.length ? fuRows.map(function (l, i) {
    var parts = l.split('|');
    return '<div class="qa-chip" style="margin:0 6px 6px 0">Q' + (i + 1) + ' ' + esc(parts[0].trim()) + '</div><p class="small muted">→ ' + esc((parts[1] || '').trim()) + '</p>';
  }).join('') : '<span class="tag tag-danger">缺少追问（R03 必填 ≥1 条）</span>');
  pv += sec('⑧ 版本差异', q.ver ? '<p class="small" style="color:var(--lab-text-2)">' + esc(q.ver) + '</p>' : '');
  document.getElementById('edPreview').innerHTML = pv;
  /* 实时机检（R03 / R04 / R07 / R08 与 svc-bank 导入器同构） */
  var checks = [];
  function chip(ok, label, note) {
    return '<span class="tag ' + (ok ? 'tag-success' : 'tag-danger') + '">' + (ok ? '✓' : '✗') + ' ' + label + (note ? ' · ' + note : '') + '</span> ';
  }
  var qLen = (q.quick || '').length;
  checks.push(chip(qLen >= 30 && qLen <= 200, 'R04 速答长度', qLen + '/30~200'));
  var dLen = (q.deep || '').length;
  checks.push(chip(dLen >= 300, 'R04 深度 ≥300 字', dLen + ' 字'));
  var langM = /```([a-zA-Z]+)\n/.exec(q.code || '');
  checks.push(chip(!!langM, 'R08 代码围栏', langM ? langM[1] : '缺失'));
  var verHit = /(JDK\s?\d|Java\s?\d+|Spring\s?Boot|Vue\s?\d|Node\s?\d+|React\s?\d*)\s*[^。；\n]{0,20}(移除|删除|废弃|弃用)/.test((q.deep || '') + (q.quick || ''));
  checks.push(chip(!verHit || !!(q.ver || '').trim(), 'R07 版本断言', verHit ? '命中 → 需非空版本差异' : '未命中'));
  checks.push(chip(!!(q.title || '').trim() && (q.title || '').length <= 200, 'R03 标题必填 ≤200'));
  checks.push(chip(fuRows.length >= 1 && fuRows.length <= 5, 'R03 追问 1~5 条', fuRows.length + ' 条'));
  var score = checks.filter(function (c) { return c.indexOf('tag-success') >= 0; }).length * 100 / checks.length;
  checks.push('<span class="tag ' + (score === 100 ? 'tag-success' : 'tag-warning') + '">质检分估算 ' + Math.round(60 + score * 0.4) + '/100</span>');
  document.getElementById('edChecks').innerHTML = checks.join('');
}
function edSave(publish) {
  edRefresh();
  var q = editorData;
  var fuRows = (q.fu || '').split('\n').filter(function (l) { return l.trim(); });
  var pass = !!(q.title || '').trim()
    && (q.quick || '').length >= 30 && (q.quick || '').length <= 200
    && (q.deep || '').length >= 300
    && /```[a-zA-Z]+\n/.test(q.code || '')
    && fuRows.length >= 1 && fuRows.length <= 5;
  if (publish && !pass) {
    toast('上架被门禁拦截（B1103）：标题 / 速答 30~200 / 深度 ≥300 / 代码围栏 / 追问 1~5 条 有一项未过，见右侧机检预检');
    return;
  }
  editorRow.title = q.title || editorRow.title;
  editorRow.updated = todayMd();
  if (publish) { editorRow.st = 'on'; editorRow.qc = 'pass'; editorRow.score = Math.max(editorRow.score, 90); }
  audit('QUESTION_UPDATE', 'question #' + editorRow.id, publish ? '{save+publish}' : '{save draft}');
  toast(publish ? '已保存并上架（qc_status=1 · quality_score ≥80 通过 B1103 门禁）· 审计已落 QUESTION_UPDATE' : '草稿已保存 · 审计已落 QUESTION_UPDATE');
  renderDashboard();
}

/* ================= 批量导入（A4：dry-run / 正式增量 upsert） ================= */
var importMode = 'dry';
function setImportMode(m) {
  importMode = m;
  renderImport();
}
function renderImport() {
  ['import-dry', 'import-run'].forEach(function (m) {
    var b = document.getElementById('btn-' + m);
    if (b) { b.classList.toggle('active', importMode === (m === 'import-dry' ? 'dry' : 'run')); }
  });
  var ins = IMPORT_FILE.entries.filter(function (e) { return e.act === 'insert'; }).length;
  var upd = IMPORT_FILE.entries.filter(function (e) { return e.act === 'update'; }).length;
  var skip = IMPORT_FILE.entries.filter(function (e) { return e.act === 'skip'; }).length;
  var err = IMPORT_FILE.entries.filter(function (e) { return e.act === 'error'; }).length;
  document.getElementById('impSum').innerHTML =
    '<div class="card bsum"><div class="v">' + IMPORT_FILE.total + '</div><p class="muted small">解析条目</p></div>' +
    '<div class="card bsum"><div class="v" style="color:var(--lab-brand)">' + ins + '</div><p class="muted small">' + (importMode === 'dry' ? '将新增' : '新增') + ' insert</p></div>' +
    '<div class="card bsum"><div class="v" style="color:var(--lab-warning)">' + upd + '</div><p class="muted small">' + (importMode === 'dry' ? '将更新' : '更新') + ' update</p></div>' +
    '<div class="card bsum"><div class="v">' + skip + '</div><p class="muted small">跳过 skip</p></div>' +
    '<div class="card bsum"><div class="v" style="color:var(--lab-danger)">' + err + '</div><p class="muted small">阻断 errors</p></div>';
  var actName = { insert:'<span class="tag tag-brand">insert</span>', update:'<span class="tag tag-warning">update</span>', skip:'<span class="tag">skip</span>', error:'<span class="tag tag-danger">error</span>' };
  document.getElementById('impEntries').innerHTML = IMPORT_FILE.entries.map(function (e) {
    return '<tr><td>' + e.no + '</td><td class="truncate" style="max-width:260px">' + esc(e.title) + '</td>' +
      '<td>' + actName[e.act] + '</td><td class="small muted">' + (e.rule ? esc(e.rule) : '—') + '</td>' +
      '<td class="small muted">' + esc(e.note || e.msg || 'biz_key 未命中 → 插入') + '</td></tr>';
  }).join('');
  document.getElementById('impHint').innerHTML = importMode === 'dry'
    ? '当前模式：<b>dry-run 预检</b>——只做 Schema/规则机检与三态预演，<b>不落库</b>；阻断条目（R02 / R11）整条拒绝并给出可修复原因。确认预检通过后再切「正式导入」。'
    : '当前模式：<b>正式增量导入</b>——按 biz_key（岗位+分类+归一化标题）执行 insert/update/skip 三态 upsert；阻断条目仍拒绝；事务完成后落 batch 级质检与审计。';
  document.getElementById('impBtnRun').style.display = importMode === 'run' ? 'inline-flex' : 'none';
  var rows = IMPORT_BATCHES.map(function (b) {
    return '<tr><td>#' + b.no + '</td><td>' + esc(b.file) + '</td><td>' + b.pos + '</td><td>' + b.total + '</td>' +
      '<td>' + b.ins + '</td><td>' + b.upd + '</td><td>' + b.skip + '</td><td>' + (b.err ? '<span style="color:var(--lab-danger)">' + b.err + '</span>' : '0') + '</td>' +
      '<td>' + (b.mode === '预检' ? '<span class="tag">预检</span>' : '<span class="tag tag-brand">正式</span>') + '</td>' +
      '<td><span class="tag tag-success">' + b.st + '</span></td><td class="small muted">' + b.at + '</td></tr>';
  }).join('');
  document.getElementById('impBatches').innerHTML = rows;
}
function runImport() {
  var ins = IMPORT_FILE.entries.filter(function (e) { return e.act === 'insert'; }).length;
  var upd = IMPORT_FILE.entries.filter(function (e) { return e.act === 'update'; }).length;
  var skip = IMPORT_FILE.entries.filter(function (e) { return e.act === 'skip'; }).length;
  var err = IMPORT_FILE.entries.filter(function (e) { return e.act === 'error'; }).length;
  var no = Math.max.apply(null, IMPORT_BATCHES.map(function (b) { return b.no; })) + 1;
  IMPORT_BATCHES.unshift({ no:no, file:IMPORT_FILE.name, pos:IMPORT_FILE.pos, total:IMPORT_FILE.total, ins:ins, upd:upd, skip:skip, err:err, mode:'正式', st:'完成', at:todayMd() + ' ' + pad2(new Date().getHours()) + ':' + pad2(new Date().getMinutes()) });
  audit('IMPORT', 'batch #' + no, '{inserted:' + ins + ', updated:' + upd + ', skipped:' + skip + ', errors:' + err + '}');
  toast('正式导入完成：insert ' + ins + ' · update ' + upd + ' · skip ' + skip + ' · 阻断 ' + err + '（审计已落 IMPORT）');
  renderImport(); renderDashboard();
}

/* ================= 质检工作台（A5：R 规则处理流转 + 角标联动） ================= */
var qcFilter = { st:'0', rule:'' };
function setQc(key, val) { qcFilter[key] = val; renderQc(); }
function renderQc() {
  document.getElementById('qcPendingTag').textContent = '待处理 ' + qcPending();
  document.getElementById('qcBadge').textContent = qcPending();
  document.getElementById('qcBadge').style.display = qcPending() ? 'inline-grid' : 'none';
  var list = QC_ISSUES.filter(function (i) {
    if (qcFilter.st !== 'all' && String(i.st) !== qcFilter.st) { return false; }
    if (qcFilter.rule && i.rule.indexOf(qcFilter.rule) < 0) { return false; }
    return true;
  });
  var stTag = { 0:'<span class="tag tag-warning">待处理</span>', 1:'<span class="tag tag-success">已修复</span>', 2:'<span class="tag">已忽略</span>' };
  document.getElementById('qcRows').innerHTML = list.map(function (i) {
    var ops = i.st === 0
      ? '<button class="btn btn-sm btn-primary" onclick="qcHandle(' + i.id + ',1)">标记已修复</button> <button class="btn btn-sm" onclick="qcHandle(' + i.id + ',2)">忽略</button>'
      : '<span class="muted small">已流转</span>';
    return '<tr><td>' + i.id + '</td><td><span class="sev s' + i.sev + '">' + (i.sev === 2 ? '警告' : '提示') + '</span></td>' +
      '<td>' + esc(i.rule) + '</td><td class="truncate" style="max-width:200px">' + esc(i.q) + '</td>' +
      '<td class="small muted">' + esc(i.sum) + '</td><td>' + i.batch + '</td><td>' + stTag[i.st] + '</td>' +
      '<td style="white-space:nowrap">' + ops + '</td></tr>';
  }).join('') || '<tr><td colspan="8" class="muted" style="text-align:center;padding:24px">该筛选下无问题</td></tr>';
}
function qcHandle(id, act) {
  var i = QC_ISSUES.filter(function (x) { return x.id === id; })[0];
  i.st = act;
  audit('QC_RESOLVE', 'qc_issue #' + id, '{' + (act === 1 ? '已修复' : '已忽略') + ' · ' + i.rule.split(' ')[0] + '}');
  var q = ADMIN_QS.filter(function (x) { return x.id === i.qid; })[0];
  if (act === 1 && q) { q.qc = 'pass'; q.score = Math.min(96, q.score + 25); }
  toast('#' + id + ' 已' + (act === 1 ? '修复（quality_score 重算' + (q ? ' → ' + q.score + ' 分' : '') + '）' : '忽略（扣分清除）') + ' · 待处理角标已联动');
  renderQc(); renderDashboard(); renderQuestions();
}

/* ================= 岗位 / 分类 / 知识点（A6） ================= */
var TAXO = {
  java: { name:'Java 后端', target:500, done:500, cats:[
    ['java-basics','Java 基础与语法',55,55],['collections','集合框架',45,45],['concurrent','并发编程',75,75],
    ['jvm','JVM 与调优',65,65],['mysql','MySQL 与存储',55,55],['redis','Redis 与缓存',45,45],
    ['spring','Spring 生态',50,50],['distributed','分布式与微服务',43,45],['mq','消息队列',30,30],['design','系统设计与场景',37,35] ],
    nodes:[['并发编程','线程池',15,15,true],['并发编程','volatile 与 JMM',12,12,true],['并发编程','AQS 与 CAS',10,10,true],
      ['集合框架','HashMap 原理',15,15,true],['集合框架','ConcurrentHashMap',10,10,true],['JVM 与调优','GC 算法与收集器',18,18,true],
      ['MySQL 与存储','索引',15,15,true],['MySQL 与存储','事务与锁',15,15,true],['Redis 与缓存','缓存三大问题',12,12,true],
      ['Spring 生态','IOC 与 AOP',12,12,true],['分布式与微服务','网关与限流',9,10,true],['系统设计与场景','经典场景设计',19,20,false]] },
  frontend: { name:'前端', target:300, done:300, cats:[
    ['html-css','HTML/CSS 基础',45,45],['js-core','JavaScript 核心',65,65],['typescript','TypeScript',25,25],
    ['vue3','Vue 3 生态',55,55],['browser-network','浏览器与网络',45,45],['engineering','工程化与性能',33,35],['coding','手写题与算法场景',32,30] ],
    nodes:[['JavaScript 核心','异步与事件循环',15,15,true],['JavaScript 核心','原型与闭包',12,12,true],['Vue 3 生态','响应式原理',12,12,true],
      ['Vue 3 生态','组件与通信',12,12,true],['HTML/CSS 基础','Flex 与 Grid',12,12,true],['浏览器与网络','HTTP 与 HTTPS',12,12,true],
      ['工程化与性能','性能优化',11,12,false],['手写题与算法场景','高频手写题',18,18,true]] }
};
var taxoTab = 'java';
function setTaxoTab(t) { taxoTab = t; renderTaxonomy(); }
function renderTaxonomy() {
  document.getElementById('txPos').innerHTML =
    '<div class="tree-line"><b>Java 后端</b><span class="tag tag-success">上架</span><span class="cnt">500 / 500 ✓ · 上架 492 · 草稿 8</span></div>' +
    '<div class="tree-line"><b>前端</b><span class="tag tag-success">上架</span><span class="cnt">300 / 300 ✓ · 上架 296 · 草稿 4</span></div>' +
    '<div class="tree-line"><b>测试</b><span class="tag">预留灰态</span><span class="cnt">0 / 配额待定</span></div>' +
    '<div class="tree-line"><b>运维</b><span class="tag">预留灰态</span><span class="cnt">0 / 配额待定</span></div>';
  document.getElementById('txTabs').innerHTML = Object.keys(TAXO).map(function (p) {
    return '<span class="tag' + (taxoTab === p ? ' tag-brand' : '') + '" style="cursor:pointer" onclick="setTaxoTab(\'' + p + '\')">' + TAXO[p].name + '</span>';
  }).join(' ');
  var t = TAXO[taxoTab];
  var html = t.cats.map(function (c) {
    var full = c[2] === c[3], over = c[2] > c[3];
    var pct = Math.round(c[2] / c[3] * 100);
    return '<div class="tree-line"><b>' + esc(c[1]) + '</b>' +
      (full ? '<span class="tag tag-success">达标</span>' : over ? '<span class="tag tag-warning">R13 偏差 +' + Math.round((c[2] - c[3]) / c[3] * 100) + '%</span>' : '<span class="tag tag-warning">缺口 ' + (c[3] - c[2]) + '</span>') +
      '<div class="progress" style="width:110px;margin-left:auto"><i style="width:' + Math.min(100, pct) + '%"></i></div>' +
      '<span class="cnt">' + c[2] + ' / ' + c[3] + '</span></div>';
  }).join('');
  html += '<div class="hairline" style="margin:8px 0"></div>';
  html += t.nodes.map(function (n) {
    return '<div class="tree-line lv2"><span>' + esc(n[0]) + ' · ' + esc(n[1]) + '</span>' +
      (n[4] ? '<span class="tag tag-freq1">高频白名单</span>' : '') +
      '<span class="cnt">' + n[2] + ' / ' + n[3] + '</span></div>';
  }).join('');
  document.getElementById('txTree').innerHTML = html;
}
function txAdd(kind) {
  toast('原型演示：新增' + kind + '走 B4105 唯一键校验（code/slug 冲突返回 409）');
}

/* ================= 路线与题单 / 试卷 / 用户 / 设置 / 审计 ================= */
function renderRoutesMgmt() {
  document.getElementById('rmRows').innerHTML = ADMIN_ROUTES.map(function (r, idx) {
    var ops = '';
    if (r.type.indexOf('路线') === 0) { ops += '<a onclick="toast(\'原型演示：编辑阶段（stage→题目序列，拖拽排序）\')">编辑阶段</a> · '; }
    ops += '<a onclick="toast(\'原型演示：编辑' + (r.type.indexOf('路线') === 0 ? '排序题目' : '题目') + '\')">编辑题目</a>';
    ops += r.st === 'on' ? ' · <a style="color:var(--lab-danger)" onclick="rmToggle(' + idx + ')">下架</a>' : ' · <a onclick="rmToggle(' + idx + ')">上架/发布</a>';
    return '<tr><td>' + esc(r.name) + '</td><td>' + esc(r.type) + '</td><td>' + r.pos + '</td><td>' + esc(r.n) + '</td>' +
      '<td>' + r.learners + '</td><td>' + (r.st === 'on' ? '<span class="tag tag-success">上架</span>' : '<span class="tag tag-warning">草稿</span>') + '</td>' +
      '<td class="small" style="white-space:nowrap">' + ops + '</td></tr>';
  }).join('');
}
function rmToggle(idx) {
  var r = ADMIN_ROUTES[idx];
  r.st = r.st === 'on' ? 'draft' : 'on';
  audit('CONTENT_UPDATE', 'route/playlist「' + r.name + '」', '{status:' + (r.st === 'on' ? '上架' : '下架') + '}');
  toast('「' + r.name + '」已' + (r.st === 'on' ? '上架' : '下架') + ' · 审计已落 CONTENT_UPDATE');
  renderRoutesMgmt();
}
function renderExams() {
  document.getElementById('examRows').innerHTML = ADMIN_EXAMS.map(function (e, idx) {
    var ops = '';
    ops += '<a onclick="toast(\'原型演示：编辑组卷配置（分类×难度×数量×时长；E1101 校验题源充足）\')">编辑</a> · ';
    ops += '<a onclick="examReretake(' + idx + ')">重抽题目</a>';
    ops += e.st === 'on' ? ' · <a style="color:var(--lab-danger)" onclick="examToggle(' + idx + ')">下架</a>' : ' · <a onclick="examToggle(' + idx + ')">发布</a>';
    return '<tr><td>' + esc(e.name) + '</td><td>' + e.pos + '</td><td><span class="tag">' + e.mode + '</span></td>' +
      '<td class="small muted">' + esc(e.cfg) + '</td><td>' + esc(e.n) + '</td><td>' + e.sessions + '</td><td>' + e.avg + '</td>' +
      '<td>' + (e.st === 'on' ? '<span class="tag tag-success">上架</span>' : '<span class="tag tag-warning">草稿</span>') + '</td>' +
      '<td class="small" style="white-space:nowrap">' + ops + '</td></tr>';
  }).join('');
}
function examToggle(idx) {
  var e = ADMIN_EXAMS[idx];
  e.st = e.st === 'on' ? 'draft' : 'on';
  audit('CONTENT_UPDATE', 'paper「' + e.name + '」', '{status:' + (e.st === 'on' ? '上架' : '下架') + '}');
  toast('试卷「' + e.name + '」已' + (e.st === 'on' ? '上架（E4103：被引用可下架不可删）' : '下架'));
  renderExams();
}
function examReretake(idx) {
  var e = ADMIN_EXAMS[idx];
  e.cfg = e.cfg.replace(/(并发|集合|MySQL|Redis|前端)/, function (m) { return m + '·已重抽'; });
  audit('CONTENT_UPDATE', 'paper「' + e.name + '」', '{重抽题目 · 快照隔离，进行中考试不受影响}');
  toast('已重抽题目：进行中考试走快照隔离不受影响（05 §5.4.5）');
  renderExams();
}
var userFilter = { kw:'', st:'', role:'' };
function userKw(v) { userFilter.kw = v.trim().toLowerCase(); renderUsers(); }
function setUserF(key, v) { userFilter[key] = v; renderUsers(); }
function renderUsers() {
  var stTag = { 1:'<span class="tag tag-success">正常</span>', 0:'<span class="tag tag-danger">禁用</span>' };
  var list = ADMIN_USERS.filter(function (u) {
    if (userFilter.st !== '' && String(u.st) !== userFilter.st) { return false; }
    if (userFilter.role && u.role !== userFilter.role) { return false; }
    if (userFilter.kw && (u.name + ' ' + u.nick).toLowerCase().indexOf(userFilter.kw) < 0) { return false; }
    return true;
  });
  document.getElementById('userRows').innerHTML = list.map(function (u) {
    var ops = (u.st === 1 ? '<a style="color:var(--lab-danger)" onclick="userToggle(' + u.id + ')">禁用</a>' : '<a onclick="userToggle(' + u.id + ')">启用</a>') +
      ' · <a onclick="userRole(' + u.id + ')">改角色</a> · <a onclick="toast(\'原型演示：重置密码走管理员通道，新密码不入日志（脱敏红线）\')">重置密码</a>';
    return '<tr><td>' + u.id + '</td><td>' + esc(u.name) + '</td><td>' + esc(u.nick) + '</td>' +
      '<td><span class="tag' + (u.role === 'ADMIN' ? ' tag-brand' : '') + '">' + u.role + '</span></td>' +
      '<td>' + stTag[u.st] + '</td><td>' + u.wx + '</td><td class="small muted">' + u.last + '</td><td class="small muted">' + u.reg + '</td>' +
      '<td class="small" style="white-space:nowrap">' + ops + '</td></tr>';
  }).join('') || '<tr><td colspan="9" class="muted" style="text-align:center;padding:24px">无匹配用户</td></tr>';
}
function userToggle(id) {
  var u = ADMIN_USERS.filter(function (x) { return x.id === id; })[0];
  u.st = u.st === 1 ? 0 : 1;
  audit('USER_DISABLE', 'user #' + id, u.st === 0 ? '{disable}' : '{enable}');
  toast('用户「' + u.name + '」已' + (u.st === 0 ? '禁用（登录返回 U2102）' : '启用'));
  renderUsers();
}
function userRole(id) {
  var u = ADMIN_USERS.filter(function (x) { return x.id === id; })[0];
  var v = window.prompt('将用户「' + u.name + '」的角色改为（USER / ADMIN）：', u.role);
  if (v === null) { return; }
  v = v.trim().toUpperCase();
  if (v !== 'USER' && v !== 'ADMIN') { toast('角色仅支持 USER / ADMIN'); return; }
  u.role = v;
  audit('USER_ROLE', 'user #' + id, '{role→' + v + '}');
  toast('角色已改为 ' + v + ' · 审计已落 USER_ROLE');
  renderUsers();
}
function cfgToggle(id) {
  var tag = document.getElementById(id);
  var on = tag.classList.contains('tag-success');
  tag.classList.toggle('tag-success', !on);
  tag.classList.toggle('tag-danger', on);
  tag.textContent = on ? '关' : '开';
  toast('配置已切换 → ' + (on ? '关闭' : '开启') + '（sys_config · O4101 键冲突校验）');
}
function saveAiCfg() {
  var qa = +document.getElementById('cfgQa').value || 20;
  var iv = +document.getElementById('cfgIv').value || 3;
  try { localStorage.setItem('lab-ai-cfg', JSON.stringify({ qa: qa, iv: iv })); } catch (e) { /* ignore */ }
  audit('CONFIG_UPDATE', 'ai.chat.daily-limit / ai.interview.daily-limit', '{qa:' + qa + ', iv:' + iv + '}');
  toast('已保存：助教 ' + qa + ' 次/日 · 面试 ' + iv + ' 场/日 —— 打开用户端 user.html 即时生效（跨页联动）');
}
function saveSysCfg() {
  var n = +document.getElementById('cfgImport').value || 100;
  audit('CONFIG_UPDATE', 'import.max-questions-per-file', '{' + n + '}');
  toast('单文件导入上限已保存：' + n + ' 题（超出整文件拒绝 · F3）');
}
var auditFilter = { act:'', kw:'' };
function setAuditAct(v) { auditFilter.act = v; renderAudit(); }
function auditKw(v) { auditFilter.kw = v.trim().toLowerCase(); renderAudit(); }
function renderAudit() {
  var list = AUDIT_LOGS.filter(function (l) {
    if (auditFilter.act && l.act !== auditFilter.act) { return false; }
    if (auditFilter.kw && (l.who + ' ' + l.tgt + ' ' + l.det).toLowerCase().indexOf(auditFilter.kw) < 0) { return false; }
    return true;
  });
  document.getElementById('auditRows').innerHTML = list.map(function (l) {
    return '<tr><td class="small muted">' + l.at + '</td><td>' + l.who + '</td><td>' + l.svc + '</td>' +
      '<td><span class="tag">' + l.act + '</span></td><td>' + esc(l.tgt) + '</td><td class="small muted">' + esc(l.det) + '</td></tr>';
  }).join('') || '<tr><td colspan="6" class="muted" style="text-align:center;padding:24px">无匹配日志</td></tr>';
}

/* ================= 启动 ================= */
var initAdminHash = location.hash.replace(/^#\//, '').split('?')[0];
go(ADMIN_VIEWS.indexOf(initAdminHash) >= 0 ? initAdminHash : 'dashboard');

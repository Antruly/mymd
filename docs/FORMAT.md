# MyMD 存储格式 v1（已冻结）

> 这份文件从 2026-12-03 起冻结。之后任何版本都必须能读 v1 数据；新格式只能通过新版本号并行支持，禁止原地改写旧格式。
> 生成兼容性基准文件的脚本：`scripts/make_golden_fixtures.py`；校验测试：`app/src/test/kotlin/com/mymd/app/crypto/GoldenVaultTest.kt`。

## 1. 密钥

| 项 | 值 |
|---|---|
| 主密钥 | 32 字节随机，导出文本 `MYMD-KEY-1:` + Base64(master) |
| 本地保存 | AndroidKeyStore 别名 `mymd-vault-key` 包裹后存 `SharedPreferences("vault")/master_wrapped` |
| KEK | `HKDF-SHA256(ikm = master, salt = "MyMD|vault|v1", info = "wrap|" + password(UTF-8), L = 32)` |
| 文件密钥 | 每个 blob 随机 32 字节，被 KEK 用 AES-256-GCM 包裹 |
| 密码 | 永不落盘 |

HKDF 为 RFC 5869 标准实现（extract-then-expand，sha256）。

## 2. Blob（每个视频/照片/索引都是一份 blob）

固定头 **88 字节**，小端：

| 偏移 | 长度 | 内容 |
|---|---|---|
| 0 | 4 | ASCII `MYMD` |
| 4 | 1 | 版本 `0x01` |
| 5 | 1 | flags（v1 恒为 0） |
| 6 | 2 | chunkSize，单位 KiB；0 表示默认 1024 KiB |
| 8 | 8 | 明文总长度 plainSize（u64） |
| 16 | 4 | 元数据密文长度 metaLen（u32，含 16 字节 tag） |
| 20 | 8 | nonceBase |
| 28 | 48 | wrappedKey = GCM(KEK, nonceBase‖0xFFFFFFFF, fileKey‖tag)，AAD = `MYMDKEY` |
| 76 | 12 | metaNonce = nonceBase‖0xFFFFFFFE（冗余存放，读取时校验） |
| 88 | metaLen | metaCipher = GCM(**fileKey**, nonceBase‖0xFFFFFFFE)，AAD = `MYMDMETA` |
| 88+metaLen | — | 数据块：第 i 块 = GCM(fileKey, nonceBase‖i, chunk_i‖tag)，AAD = `MYMD` + 版本字节 + i(u32 BE) |

- 所有 GCM：AES-256、128-bit tag、tag 附在密文尾部；nonce = 8 字节 nonceBase + 4 字节大端序号。
- `wrappedKey` 与 meta 的序号分别是 `0xFFFFFFFF`、`0xFFFFFFFE`；数据块从 `0` 开始。
- 明文块长度 = min(chunkSize, plainSize - i×chunkSize)，密文块长度 = 明文长度 + 16。
- meta 明文 JSON（UTF-8，键顺序固定，便于兼容）：`{"name":"…","mime":"…","addedAt":<epochMillis>}`；name 允许任意 Unicode，必须转义。
- 读取方对任何 tag 校验失败一律 `CorruptVaultException`，不得降级返回部分明文。

## 3. 索引（`data/VaultStore.kt`）

- 索引本身是一份密文，文件名 = `derivedName(master, "index")`，内容 = `nonce(12) ‖ AESGCM(KEK, JSON) ‖ tag(16)`，AAD = `MYMD-INDEX`。
- canary 文件名 = `derivedName(master, "canary")`，内容是一份普通 blob（32 字节明文）。
- `derivedName(master, tag)` = `hex(HMAC-SHA256(master, tag))[0..31]`。
- 索引 JSON v1：

```json
{"version":1,
 "folders":[{"id":"f_ab12","name":"旅行"}],
 "entries":[{"blob":"<32 hex>","alias":"保险箱视频 01","folder":"f_ab12|null",
             "size":815290,"durationMs":8023,"isVideo":true,"addedAt":1796275914398,
             "origName":"可选，原文件名（仅密文内）"}]}
```

- v1 不保证未知字段被保留：**以后只允许新增字段，读取时忽略未知字段，写回时必须原样保留自己不认识但读到的字段**。

## 4. 磁盘布局

```
vault/<32 hex>            每个条目/索引/canary 都是这样的随机名（无前缀、无扩展名）
```

- 任何情况下都不得把原始文件名、别名、目录名、扩展名写在 `vault/` 目录里。
- v0 旧布局（`blob_<hex>`、`index.json`、`canary`）只允许被迁移读取一次：先复制成新名字，校验能解开，再删除旧文件；迁移必须可重入（中断后重跑不丢数据）。

## 5. 备份 zip

- 内容 = `vault/` 下的全部文件（仍是密文，文件名保持随机），不加 manifest、不加明文。
- 导入：解压到临时目录 → 用当前 KEK 解 canary 与索引验证 → 合并（重名 blob 重新生成随机名；文件夹按名称去重）→ 原子写回索引 → 删除临时目录。

## 6. 兼容性规则（强制）

1. **只增不改**：v1 字段/字节偏移永不改动；需要变更时提升版本字节并同时保留 v1 读取路径。
2. **不删未知数据**：读到未知字段或未知文件（非 32 hex 名）时不删除、不改名，只在日志里记数量。
3. **升级前备份**：任何涉及 `vault/` 的迁移代码，必须在同一事务里保留旧文件直到新文件验证通过；失败恢复旧文件。
4. **基准文件回归**：`GoldenVaultTest` 用固定的 master/password/plaintext 校验 v1 blob 与 v1 索引，任何加密改动都必须让这些测试继续通过。
5. **不许回退**：读取到 version > 1 时拒绝打开并提示「请升级 App」，不得尝试降级解析。

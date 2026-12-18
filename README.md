# auction-rjgc · 商品房竞拍 · 软件工程小组作业

应用使用 Java 21、Spring Boot 4 和 MySQL 8。默认地址为 `http://localhost:8051`，会话由 `JSESSIONID` 保持，接口时间统一使用北京时间（`+08:00`）。

联调时可查阅[接口文档](商品房竞拍系统接口文档.md)。

## 初始化和启动

启动 MySQL 后，在项目根目录运行：

```bash
mysql -u root -p < db/schema.sql
mysql -u root -p < db/demo-user.sql
```

升级已有数据库时，运行以下迁移以支持撤销发布、独立小区字段、登录冻结和房源搜索缓存。

```bash
mysql -u root -p < db/migrate-auction-withdrawn.sql
mysql -u root -p < db/migrate-property-community.sql
mysql -u root -p < db/migrate-login-lockout.sql
mysql -u root -p < db/migrate-auction-search-cache.sql
mysql -u root -p < db/migrate-auction-anti-sniping.sql
```

应用默认连接 `jdbc:mysql://localhost:3306/property_auction`。通过 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 设置数据源，或在项目根目录创建本地文件 `application-local.yml`：

```yaml
spring:
  datasource:
    username: "你的 MySQL 用户名"
    password: "你的 MySQL 密码"
```

```bash
./mvnw spring-boot:run
```

Windows 使用 `mvnw.cmd spring-boot:run`。下列账号的演示密码均为 `demo-password`，数据库中只保存 BCrypt 哈希。

| 用户名 | 角色 |
| --- | --- |
| `seller_demo` | 卖方 `SELLER` |
| `reviewer_demo` | 审核员 `REVIEWER` |
| `buyer_a` | 竞买人 `BIDDER` |
| `buyer_b` | 竞买人 `BIDDER` |

前端是 `frontend/` 下独立运行的 Node.js 工程。启动后端后，在该目录运行 `npm start`，然后打开 `http://localhost:8052`。前端默认将 API 请求转发到本机的 HTTP 8051 后端。

## 房源搜索缓存

`GET /api/auctions` 使用 Redis 缓存筛选命中的场次 ID，默认保留 30 秒。每次仍从 MySQL 读取当前价格、竞拍阶段所需的时间和场次可见性。审核通过和撤销发布会在事务内更新目录版本，后续请求使用新版本的缓存键。

Redis 默认连接 `localhost:6379`。本地可用 Docker 启动 Redis。

```bash
docker run --rm --name auction-redis -p 127.0.0.1:6379:6379 redis:7.4-alpine
```

可用 `REDIS_HOST`、`REDIS_PORT` 和 Spring Boot 的 `SPRING_DATA_REDIS_PASSWORD` 环境变量配置连接。Redis 无法连接时搜索会回源到 MySQL。只运行 MySQL 时可设 `AUCTION_SEARCH_CACHE_ENABLED=false`，跳过 Redis 查找。

## 运行集成测试

在单独的数据库运行测试。测试会启动 HTTP 服务、提交业务请求，并在结束时清理用例创建的数据。

```bash
sed 's/property_auction/property_auction_test/g' db/schema.sql db/migrate-auction-withdrawn.sql db/migrate-property-community.sql db/migrate-login-lockout.sql db/migrate-auction-search-cache.sql db/migrate-auction-anti-sniping.sql db/demo-user.sql | mysql -u root -p
DB_URL=jdbc:mysql://localhost:3306/property_auction_test AUCTION_SEARCH_CACHE_ENABLED=false ./mvnw verify
```

运行 Redis 专项测试时，连接独立 Redis，并设置 `AUCTION_RUN_REDIS_TESTS=true` 和 `AUCTION_SEARCH_CACHE_ENABLED=true`。

覆盖登录与角色权限、房源驳回重提、行情与历史、两会话并发报价、跨截止等锁、报价与落槌竞争、事务回滚和重复落槌。

## 双会话演示

在运行应用的终端之外，使用 Bash、curl 和 Python 3。先登录四个账号，各自保留 Cookie：

```bash
base=http://localhost:8051
demo_dir=$(mktemp -d)
for account in seller_demo reviewer_demo buyer_a buyer_b; do
  curl -fsS -c "$demo_dir/$account.cookie" "$base/api/login" \
    -H 'Content-Type: application/json' \
    -d "{\"username\":\"$account\",\"password\":\"demo-password\"}"
  echo
done
```

下面的命令创建两场拍卖并通过审核。开拍时间设为提交后约 45 秒，竞拍持续 30 秒。

```bash
submit() {
  python3 - "$1" <<'PY' | curl -fsS -b "$demo_dir/seller_demo.cookie" \
    -H 'Content-Type: application/json' -d @- "$base/api/seller/listings"
import json
import sys
from datetime import datetime, timedelta, timezone

start = datetime.now(timezone(timedelta(hours=8))) + timedelta(seconds=45)
print(json.dumps(dict(title=sys.argv[1], address="春和路 18 号", area=89.5,
                      layout="三室两厅", startPrice=1000000, step=10000,
                      startAt=start.isoformat(), endAt=(start + timedelta(seconds=30)).isoformat())))
PY
}

auction_id() {
  python3 -c 'import json, sys; print(json.load(sys.stdin)["auctionId"])'
}

sold_id=$(submit '双会话同价演示' | auction_id)
unsold_id=$(submit '无报价流拍演示' | auction_id)
for id in "$sold_id" "$unsold_id"; do
  curl -fsS -b "$demo_dir/reviewer_demo.cookie" "$base/api/reviews/$id" \
    -H 'Content-Type: application/json' -d '{"decision":"APPROVE"}'
  echo
done
```

在场次详情的 `phase` 变为 `OPEN` 后，用两个竞买人账号同时向第一场报 100 万元。预期一个响应是 `201`，另一个是 `409 PRICE_TOO_LOW`，历史里只有一笔有效报价。

```bash
offer() {
  curl -sS -i -b "$demo_dir/$1.cookie" "$base/api/auctions/$sold_id/bids" \
    -H 'Content-Type: application/json' -d '{"amount":1000000}' > "$demo_dir/$1.bid"
}

offer buyer_a & bid_a=$!
offer buyer_b & bid_b=$!
wait "$bid_a" "$bid_b"
cat "$demo_dir/buyer_a.bid" "$demo_dir/buyer_b.bid"

curl -fsS -b "$demo_dir/buyer_a.cookie" "$base/api/auctions/$sold_id/bids"
```

过了截止时间后查看两场详情。第一场的 `result.winner` 和 `result.finalPrice` 与最后一笔有效报价一致，第二场的 `result.outcome` 为 `UNSOLD`。

```bash
for id in "$sold_id" "$unsold_id"; do
  curl -fsS -b "$demo_dir/buyer_a.cookie" "$base/api/auctions/$id"
  echo
done
```

## 可选 HTTPS 演示

启用 `https` profile 后，应用在同一端口使用 HTTPS，`JSESSIONID` 增加 `Secure` 属性。在本地终端设置至少 6 个字符的 `TLS_KEYSTORE_PASSWORD`，然后生成和导出证书：

```bash
mkdir -p .local/tls
keytool -genkeypair -alias auction-local -keyalg RSA -keysize 2048 \
  -storetype PKCS12 -keystore .local/tls/auction.p12 \
  -storepass:env TLS_KEYSTORE_PASSWORD -validity 365 \
  -dname 'CN=localhost' -ext 'SAN=dns:localhost,ip:127.0.0.1'
keytool -exportcert -rfc -alias auction-local -keystore .local/tls/auction.p12 \
  -storepass:env TLS_KEYSTORE_PASSWORD -file .local/tls/auction.crt
SPRING_PROFILES_ACTIVE=https ./mvnw spring-boot:run
```

在另一个终端验证登录及 Cookie 复用：

```bash
curl --cacert .local/tls/auction.crt -i -c .local/tls/buyer.cookie \
  https://localhost:8051/api/login -H 'Content-Type: application/json' \
  -d '{"username":"buyer_a","password":"demo-password"}'
curl --cacert .local/tls/auction.crt -i -b .local/tls/buyer.cookie \
  https://localhost:8051/api/auctions
```

#!/usr/bin/env python3
"""生成压测数据集 SQL（输出到 stdout，由 run.sh 灌进 yichen_mall_perf）。

设计要点：
- 固定随机种子，同一份参数总产出同一份数据，压测前后可对比；
- 商品 ID 段与演示数据错开（SPU 100001 起、SKU 200001 起），分类 9001 起，
  避免万一灌错库也不会和演示数据 ID 撞车（撞了也有 ON DUPLICATE KEY UPDATE 兜底）；
- 名字统一带「压测商品」前缀，清理时一条 LIKE 就能定位；
- sold_count 用幂律长尾（越靠前卖得越多），让 sort=sales 的排序差异能被观测到；
- 分批 INSERT（每批 500 行），单事务提交，5000 个 SPU 约几秒灌完。

用法：
    python3 scripts/load/gen_dataset.py --spus 5000 > /tmp/perf.sql
    python3 scripts/load/gen_dataset.py --spus 300   # 冒烟用小数据集
"""

import argparse
import random
import sys

PARENTS = [(9001, "压测一级分类 A"), (9002, "压测一级分类 B"), (9003, "压测一级分类 C")]
CHILDREN = [
    (9101, 9001, "压测二级 1"),
    (9102, 9001, "压测二级 2"),
    (9103, 9001, "压测二级 3"),
    (9104, 9001, "压测二级 4"),
    (9105, 9002, "压测二级 5"),
    (9106, 9002, "压测二级 6"),
    (9107, 9002, "压测二级 7"),
    (9108, 9002, "压测二级 8"),
    (9109, 9003, "压测二级 9"),
    (9110, 9003, "压测二级 10"),
    (9111, 9003, "压测二级 11"),
    (9112, 9003, "压测二级 12"),
]

CAT_WORDS = ["保温杯", "双肩包", "蓝牙耳机", "台灯", "抱枕", "拖鞋", "咖啡豆", "马克杯",
             "手机壳", "数据线", "雨伞", "餐具套", "毛巾", "运动水壶", "记事本", "颈枕"]
ADJ_WORDS = ["轻量", "加厚", "复古", "极简", "便携", "大容量", "静音", "亲肤"]

SPU_ID_BASE = 100000
SKU_ID_BASE = 200000
BATCH = 500


def esc(s):
    return s.replace("\\", "\\\\").replace("'", "''")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--spus", type=int, default=5000, help="SPU 数量（每 SPU 3 个 SKU）")
    ap.add_argument("--seed", type=int, default=20261218)
    args = ap.parse_args()
    rnd = random.Random(args.seed)
    n = args.spus

    out = sys.stdout
    out.write("-- 由 scripts/load/gen_dataset.py 生成，勿手改\n")
    out.write("SET NAMES utf8mb4;\n")
    out.write("START TRANSACTION;\n")

    # ---- 分类 ----
    cat_rows = [f"({cid},0,'{esc(name)}',{i},1,0,0)" for i, (cid, name) in enumerate(PARENTS)]
    cat_rows += [f"({cid},{pid},'{esc(name)}',{i},1,0,0)" for i, (cid, pid, name) in enumerate(CHILDREN)]
    out.write(
        "INSERT INTO pms_category (id,parent_id,name,sort,status,tenant_id,deleted) VALUES\n"
        + ",\n".join(cat_rows)
        + "\nON DUPLICATE KEY UPDATE name=VALUES(name), status=VALUES(status), deleted=0;\n"
    )

    # ---- SPU + SKU ----
    spu_rows, sku_rows = [], []
    for i in range(n):
        spu_id = SPU_ID_BASE + i + 1
        cat_id = CHILDREN[rnd.randrange(len(CHILDREN))][0]
        name = f"压测商品 {i + 1:05d} {rnd.choice(ADJ_WORDS)}{rnd.choice(CAT_WORDS)}"
        sub = f"{rnd.choice(ADJ_WORDS)}款 · 压测数据集 · 第 {i + 1} 件"
        img = "https://placehold.co/600x600/png?text=perf"
        # 幂律长尾：rank 越小卖得越多，最大约 5000，尾部接近 0
        rank = i + 1
        sold = int(5000 / (rank ** 0.62)) + rnd.randint(0, 30)
        base_price = round(rnd.uniform(9.9, 1999), 2)
        spu_rows.append(
            f"({spu_id},{cat_id},'{esc(name)}','{esc(sub)}','{img}',1,0,0,{sold},0,0)"
        )
        for k in range(3):
            sku_id = SKU_ID_BASE + i * 3 + k + 1
            price = round(base_price * (1 + 0.15 * k) + rnd.uniform(-1, 1), 2)
            price = max(0.01, price)
            stock = rnd.choice([0, rnd.randint(1, 20), rnd.randint(21, 500)])
            attrs = '{"规格": "%s"}' % ("S/M/L".split("/")[k])
            sku_rows.append(
                f"({sku_id},{spu_id},'{esc(name)} {k + 1}号规格',{price},{stock},0,'{esc(attrs)}',1,0,0)"
            )

        if len(spu_rows) >= BATCH or i == n - 1:
            out.write(
                "INSERT INTO pms_spu (id,category_id,name,sub_title,main_image,status,score,comment_count,"
                "sold_count,tenant_id,deleted) VALUES\n" + ",\n".join(spu_rows)
                + "\nON DUPLICATE KEY UPDATE status=VALUES(status), sold_count=VALUES(sold_count), deleted=0;\n"
            )
            out.write(
                "INSERT INTO pms_sku (id,spu_id,name,price,stock,locked_stock,attributes,status,tenant_id,deleted) VALUES\n"
                + ",\n".join(sku_rows)
                + "\nON DUPLICATE KEY UPDATE price=VALUES(price), stock=VALUES(stock), status=VALUES(status), deleted=0;\n"
            )
            spu_rows, sku_rows = [], []

    out.write("COMMIT;\n")
    out.write(f"-- SPU {n} 条 / SKU {n * 3} 条\n")


if __name__ == "__main__":
    main()

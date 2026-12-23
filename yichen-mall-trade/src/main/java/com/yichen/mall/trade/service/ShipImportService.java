package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.trade.dto.ShipContext;
import com.yichen.mall.trade.dto.ShipImportItem;
import com.yichen.mall.trade.dto.ShipImportReport;
import com.yichen.mall.trade.dto.ShipImportResult;
import com.yichen.mall.trade.dto.ShipImportRow;
import com.yichen.mall.trade.dto.ShipRequest;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.support.ShipRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 订单批量发货（M46）：下载模板 → 填表 → 预览（只校验）→ 执行（逐单独立事务、部分成功）。
 *
 * <p><b>刻意不加 {@code @Transactional}</b>：每行是一张独立的订单，500 单里 3 单状态变了，
 * 另外 497 单不该陪着回滚。这与 M44（商品/库存批量，一份表格要原子）相反、
 * 与 M45（售后批量）一致——「一行一张单」的表格天然可部分成功。这条差异在
 * {@code BatchRefundService} 的注释里也写过一次，后来者不要「统一」掉。
 *
 * <p><b>只做整单发完</b>：一行 = 一个运单号 = 一个包裹 = 该单剩余全部件数。拆包裹追加件数
 * 要逐单选明细，仍走单笔 {@code PUT /api/admin/orders/{id}/ship}。
 *
 * <p>发货的全部副作用（状态与 {@code ship_time} 的条件 UPDATE、包裹与包裹明细、
 * 承运商/运单号归一）只在 {@link OrderService#ship(Long, ShipRequest)} 存在一份；
 * 本类只做 CSV 解析、行级校验、状态预检与结果汇总，**不得注入任何 Mapper**
 * （由 {@code ShipImportServiceRulesTest} 用反射守住）。
 */
@Service
public class ShipImportService {

    private static final byte[] BOM = CsvCodec.BOM.getBytes(StandardCharsets.UTF_8);
    private static final String C_ORDER_NO = "orderNo";
    private static final String C_COMPANY = "company";
    private static final String C_TRACKING_NO = "trackingNo";
    private static final List<String> HEADERS = List.of(C_ORDER_NO, C_COMPANY, C_TRACKING_NO);
    private static final List<String> REQUIRED = List.of(C_ORDER_NO, C_COMPANY, C_TRACKING_NO);
    /** 单文件上限：与 M44-2 / M44-3 同口径，超了让运营分批。 */
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    /** 单次数据行上限：500 单 × 单笔 <50ms，最坏 25s，仍在 30s 请求超时内。 */
    private static final int MAX_ROWS = 500;

    private static final Logger log = LoggerFactory.getLogger(ShipImportService.class);

    private final CsvCodec csvCodec;
    private final OrderService orderService;

    public ShipImportService(CsvCodec csvCodec, OrderService orderService) {
        this.csvCodec = csvCodec;
        this.orderService = orderService;
    }

    /** 导入模板：表头 + 2 行示例（订单号换成待发货列表里的真实单号）。 */
    public byte[] templateCsv() {
        List<List<String>> rows = new ArrayList<>();
        rows.add(HEADERS);
        rows.add(List.of("Y202612231809515127700010", "顺丰速运", "SF1234567890"));
        rows.add(List.of("Y202612231809515127700011", "中通快递", "ZT9876543210"));
        return withBom(csvCodec.build(rows));
    }

    /** 模板文件名。 */
    public String templateFileName() {
        return "ship-import-template.csv";
    }

    /** 预览：只校验不落库，逐行给「能不能发 / 为什么不能发」。 */
    public ShipImportReport preview(byte[] content) {
        return analyze(content).toReport();
    }

    /**
     * 执行：逐单调 {@link OrderService#ship}（每单一个事务），允许部分成功。
     *
     * <p>结果三分：`SUCCESS` 已发货 / `SKIPPED` 状态预检不过（未下发 UPDATE）/
     * `FAILED` 行数据有错、订单不存在，或进了单笔服务后被业务规则（含并发抢状态）拒掉。
     */
    public ShipImportResult execute(byte[] content) {
        Plan plan = analyze(content);
        List<ShipImportItem> items = new ArrayList<>(plan.entries.size());
        for (Entry entry : plan.entries) {
            ShipImportRow row = entry.row;
            if (entry.kind == Kind.STATE) {
                items.add(ShipImportItem.of(row.getOrderNo(), row.getOrderId(),
                        ShipImportItem.SKIPPED, row.getOrderStatus(), row.getMessage()));
                continue;
            }
            if (entry.kind != Kind.VALID) {
                items.add(ShipImportItem.of(row.getOrderNo(), row.getOrderId(),
                        ShipImportItem.FAILED, row.getOrderStatus(), row.getMessage()));
                continue;
            }
            ShipRequest request = new ShipRequest();
            request.setCompany(row.getCompany());
            request.setTrackingNo(row.getTrackingNo());
            try {
                orderService.ship(row.getOrderId(), request);
                items.add(ShipImportItem.of(row.getOrderNo(), row.getOrderId(),
                        ShipImportItem.SUCCESS, OrderStatus.SHIPPED.getCode(),
                        "已发货（" + row.getItemCount() + " 件）"));
            } catch (BizException e) {
                items.add(ShipImportItem.of(row.getOrderNo(), row.getOrderId(),
                        ShipImportItem.FAILED, row.getOrderStatus(), e.getMessage()));
            } catch (RuntimeException e) {
                log.warn("批量发货失败：orderNo={}", row.getOrderNo(), e);
                items.add(ShipImportItem.of(row.getOrderNo(), row.getOrderId(),
                        ShipImportItem.FAILED, row.getOrderStatus(), "发货失败，请稍后重试"));
            }
        }
        return ShipImportResult.of(items);
    }

    // ---------------------------------------------------------------- 内部

    private Plan analyze(byte[] content) {
        if (content == null || content.length == 0) {
            throw new BizException("请上传 CSV 文件");
        }
        if (content.length > MAX_BYTES) {
            throw new BizException("文件不能超过 2MB，请分批导入");
        }
        List<List<String>> rows = csvCodec.parse(new String(content, StandardCharsets.UTF_8));
        if (rows.isEmpty()) {
            throw new BizException("文件内容为空");
        }
        Map<String, Integer> index = headerIndex(rows.get(0));
        List<List<String>> dataRows = rows.subList(1, rows.size());
        if (dataRows.size() > MAX_ROWS) {
            throw new BizException("单次最多导入 " + MAX_ROWS + " 行，请分批导入");
        }
        Plan plan = new Plan();
        Set<String> seenOrderNo = new HashSet<>();
        Set<String> seenTrackingNo = new HashSet<>();
        List<Entry> candidates = new ArrayList<>();
        for (int i = 0; i < dataRows.size(); i++) {
            int line = i + 2;
            List<String> cells = dataRows.get(i);
            String orderNo = cell(cells, index, C_ORDER_NO);
            String companyRaw = cell(cells, index, C_COMPANY);
            String trackingNoRaw = cell(cells, index, C_TRACKING_NO);
            if (orderNo == null && companyRaw == null && trackingNoRaw == null) {
                continue;
            }
            ShipImportRow row = new ShipImportRow();
            row.setLine(line);
            row.setOrderNo(orderNo);
            row.setCompany(companyRaw);
            row.setTrackingNo(trackingNoRaw);
            row.setMessage("");
            Entry entry = new Entry(row, Kind.INVALID);
            plan.entries.add(entry);
            if (orderNo == null) {
                fail(entry, Kind.DATA, "订单号不能为空");
                continue;
            }
            if (!seenOrderNo.add(orderNo)) {
                fail(entry, Kind.DATA, "订单号在本文件中重复出现：" + orderNo);
                continue;
            }
            try {
                row.setCompany(ShipRules.company(companyRaw));
            } catch (BizException e) {
                fail(entry, Kind.DATA, e.getMessage());
                continue;
            }
            try {
                row.setTrackingNo(ShipRules.trackingNo(trackingNoRaw));
            } catch (BizException e) {
                fail(entry, Kind.DATA, e.getMessage());
                continue;
            }
            if (!seenTrackingNo.add(row.getTrackingNo())) {
                fail(entry, Kind.DATA, "运单号在本文件中重复出现：" + row.getTrackingNo());
                continue;
            }
            candidates.add(entry);
        }
        applyContexts(plan, candidates);
        return plan;
    }

    /** 批量查一次订单上下文，再逐行判「能不能发」，避免每行一次查询。 */
    private void applyContexts(Plan plan, List<Entry> candidates) {
        if (candidates.isEmpty()) {
            return;
        }
        List<String> orderNos = candidates.stream().map(entry -> entry.row.getOrderNo()).toList();
        Map<String, ShipContext> contexts = orderService.shipContexts(orderNos);
        for (Entry entry : candidates) {
            ShipImportRow row = entry.row;
            ShipContext context = contexts.get(row.getOrderNo());
            if (context == null) {
                fail(entry, Kind.DATA, "订单不存在：" + row.getOrderNo());
                continue;
            }
            row.setOrderId(context.getId());
            row.setOrderStatus(context.getStatus());
            row.setStatusText(labelOf(context.getStatus()));
            row.setItemCount(context.getItemCount());
            row.setShippedItemCount(context.getShippedItemCount());
            if (context.getItemCount() == null || context.getItemCount() <= 0) {
                fail(entry, Kind.DATA, "订单没有可发货的明细");
                continue;
            }
            OrderStatus status;
            try {
                status = OrderStatus.of(context.getStatus());
            } catch (BizException e) {
                fail(entry, Kind.DATA, "订单状态异常，请联系技术处理");
                continue;
            }
            if (status == OrderStatus.PAID) {
                entry.kind = Kind.VALID;
                row.setValid(true);
                continue;
            }
            if (status == OrderStatus.SHIPPED && context.remainCount() > 0) {
                fail(entry, Kind.STATE, "已部分发货，请在订单详情继续追加包裹");
                continue;
            }
            fail(entry, Kind.STATE, "订单当前状态为「" + labelOf(context.getStatus()) + "」，不可发货");
        }
    }

    private Map<String, Integer> headerIndex(List<String> headerRow) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < headerRow.size(); i++) {
            String name = headerRow.get(i) == null ? "" : headerRow.get(i).trim();
            if (!name.isEmpty()) {
                index.putIfAbsent(name.toLowerCase(Locale.ROOT), i);
            }
        }
        List<String> missing = REQUIRED.stream()
                .filter(header -> !index.containsKey(header.toLowerCase(Locale.ROOT)))
                .toList();
        if (!missing.isEmpty()) {
            throw new BizException("缺少必需列：" + String.join("、", missing) + "，请使用导入模板");
        }
        return index;
    }

    private void fail(Entry entry, Kind kind, String message) {
        entry.kind = kind;
        entry.row.setValid(false);
        entry.row.setMessage(message);
    }

    private String labelOf(Integer code) {
        if (code == null) {
            return "未知状态";
        }
        for (OrderStatus status : OrderStatus.values()) {
            if (status.getCode() == code) {
                return status.getLabel();
            }
        }
        return "状态" + code;
    }

    private static String cell(List<String> cells, Map<String, Integer> index, String name) {
        Integer at = index.get(name.toLowerCase(Locale.ROOT));
        if (at == null || at >= cells.size()) {
            return null;
        }
        String raw = cells.get(at);
        String value = raw == null ? "" : raw.trim();
        return value.isEmpty() ? null : value;
    }

    private static byte[] withBom(String text) {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[BOM.length + body.length];
        System.arraycopy(BOM, 0, out, 0, BOM.length);
        System.arraycopy(body, 0, out, BOM.length, body.length);
        return out;
    }

    /** 行结果的三种性质：可执行 / 行数据本身有错 / 订单状态不符（执行时判 SKIPPED）。 */
    private enum Kind {
        VALID, DATA, STATE, INVALID
    }

    /** 解析中间态：行 + 它的性质（对外不暴露，避免把内部枚举序列化给前端）。 */
    private static final class Entry {
        private final ShipImportRow row;
        private Kind kind;

        private Entry(ShipImportRow row, Kind kind) {
            this.row = row;
            this.kind = kind;
        }
    }

    /** 解析结果：按文件顺序的条目，导出预览报告。 */
    private static final class Plan {
        private final List<Entry> entries = new ArrayList<>();

        private ShipImportReport toReport() {
            ShipImportReport report = new ShipImportReport();
            for (Entry entry : entries) {
                report.add(entry.row);
            }
            return report;
        }
    }
}

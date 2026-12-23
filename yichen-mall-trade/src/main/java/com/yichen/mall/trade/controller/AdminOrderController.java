package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.trade.dto.ShipImportReport;
import com.yichen.mall.trade.dto.ShipImportResult;
import com.yichen.mall.trade.dto.ShipRequest;
import com.yichen.mall.trade.service.LogisticsTraceService;
import com.yichen.mall.trade.service.OrderService;
import com.yichen.mall.trade.service.ShipImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 管理端订单接口。
 */
@RestController
@RequestMapping("/api/admin/orders")
@Tag(name = "管理端订单", description = "订单查询、发货（含拆包裹与 CSV 批量发货）、取消与物流轨迹")

public class AdminOrderController {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final OrderService orderService;
    private final LogisticsTraceService logisticsTraceService;
    private final ShipImportService shipImportService;

    public AdminOrderController(OrderService orderService, LogisticsTraceService logisticsTraceService,
                                ShipImportService shipImportService) {
        this.orderService = orderService;
        this.logisticsTraceService = logisticsTraceService;
        this.shipImportService = shipImportService;
    }

    /** 管理端订单列表：全量，覆盖游客与会员订单。 */
    @Operation(summary = "管理端订单分页",
            description = "pageNo 从 1 起、pageSize 默认 10；status 按订单状态精确筛选、orderNo 精确匹配；"
                    + "每项带金额拆解、发货摘要与包裹/已发件统计（packageCount/shippedItemCount/itemCount/allShipped）")
    @GetMapping
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String orderNo) {
        return R.ok(orderService.adminPage(pageNo, pageSize, status, orderNo));
    }

    /** 管理端订单详情：不校验买家归属。 */
    @Operation(summary = "管理端订单详情",
            description = "不校验买家归属。返回订单主信息、明细、包裹与物流摘要，以及金额拆解（活动/券/积分/运费/已退金额）")
    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        return R.ok(orderService.adminDetail(id));
    }

    /** 管理端取消订单：不校验买家归属。 */
    @Operation(summary = "管理端取消订单",
            description = "不校验买家归属，但仍走状态机校验：只允许「待支付」取消，回补锁定库存、释放冻结积分、退回已锁券，销量不回退。"
                    + "已支付订单请走售后退款，不能在此取消")
    @PutMapping("/{id}/cancel")
    public R<Void> cancel(@PathVariable Long id) {
        orderService.adminCancel(id);
        return R.ok();
    }

    /** 发货：已支付 → 已发货，必须登记承运商与运单号 */
    @Operation(summary = "发货（支持拆包裹）",
            description = "已支付 → 已发货。首包裹在一条条件 UPDATE 里原子写状态、ship_time、承运商与运单号；"
                    + "body 可带 items:[{orderItemId,quantity}] 只发部分（省略为剩余全部），累计已发按包裹明细求和、超发拒绝、单包裹上限 20；"
                    + "追加包裹只插包裹行、不改订单状态与 ship_time；运单号去空白转大写、4~64 位仅 [A-Z0-9-]")
    @PutMapping("/{id}/ship")
    public R<Void> ship(@PathVariable Long id,
                        @RequestBody(required = false) ShipRequest request) {
        orderService.ship(id, request);
        return R.ok();
    }

    @Operation(summary = "管理端订单物流轨迹", description = "不限买家归属；按包裹返回节点，读时懒同步")
    @GetMapping("/{id}/traces")
    public R<Map<String, Object>> traces(@Parameter(description = "订单 ID") @PathVariable Long id) {
        return R.ok(logisticsTraceService.adminTraces(id));
    }

    @Operation(summary = "下载批量发货模板",
            description = "返回表头 orderNo,company,trackingNo 与 2 行示例，UTF-8 带 BOM；"
                    + "不走统一响应包装，直接返回 text/csv 附件")
    @GetMapping("/ship/import-template")
    public ResponseEntity<byte[]> shipTemplate() {
        byte[] body = shipImportService.templateCsv();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(CSV);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(shipImportService.templateFileName()).build());
        headers.setContentLength(body.length);
        return new ResponseEntity<>(body, headers, HttpStatus.OK);
    }

    @Operation(summary = "预览批量发货",
            description = "上传 orderNo,company,trackingNo 只校验不落库，逐行返回订单状态、件数与不可发货原因；"
                    + "单文件 ≤2MB、≤500 行，文件内订单号与运单号均不得重复。"
                    + "只支持整单发完，已部分发货的订单判无效（拆包裹仍走单笔发货）")
    @PostMapping(value = "/ship/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<ShipImportReport> previewShipImport(
            @Parameter(description = "CSV 文件") @RequestParam("file") MultipartFile file) throws IOException {
        return R.ok(shipImportService.preview(file.getBytes()));
    }

    @Operation(summary = "执行批量发货",
            description = "逐单独立事务、允许部分成功：已支付订单发完转「已发货」并落包裹与明细，"
                    + "状态不符的行记为跳过（不下发更新），数据有错或执行失败的行记为失败。"
                    + "返回 requested/succeeded/skipped/failed 与逐行结果（保持文件顺序）")
    @PostMapping(value = "/ship/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<ShipImportResult> importShip(
            @Parameter(description = "CSV 文件") @RequestParam("file") MultipartFile file) throws IOException {
        return R.ok(shipImportService.execute(file.getBytes()));
    }

    @Operation(summary = "手动同步物流轨迹",
            description = "忽略 10 分钟节流强制拉渠道；已签收包裹仍跳过。返回最新轨迹与 added（本次新增节点数）")
    @PostMapping("/{id}/traces/sync")
    public R<Map<String, Object>> syncTraces(@Parameter(description = "订单 ID") @PathVariable Long id) {
        return R.ok(logisticsTraceService.syncAll(id));
    }
}

package com.yichen.mall.payment.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.MockReconChannel;
import com.yichen.mall.payment.channel.ReconChannel;
import com.yichen.mall.payment.dto.ReconBatchDetailView;
import com.yichen.mall.payment.dto.ReconBatchView;
import com.yichen.mall.payment.dto.ReconDiffView;
import com.yichen.mall.payment.dto.ReconRunRequest;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.entity.ReconBatch;
import com.yichen.mall.payment.entity.ReconDiff;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.payment.mapper.ReconBatchMapper;
import com.yichen.mall.payment.mapper.ReconDiffMapper;
import com.yichen.mall.product.service.CsvCodec;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 支付对账中心（M54）。
 *
 * <p>四条硬口径：
 * <ol>
 *   <li><b>只读支付单</b>：库内侧只调 {@code PayRecordMapper.selectSuccessForRecon}，
 *       对账全程没有一条 UPDATE 打到 {@code oms_pay_record}；差异只标记与留痕，补救仍走退款/补录；</li>
 *   <li><b>快照语义</b>：批次汇总是对账那一刻的数，差异被处理或忽略都不改金额，只有 status 会推进；</li>
 *   <li><b>账期锚点</b>是 {@code pay_time} 的日期，与看板 GMV、结算单同一口径，左闭右开
 *       {@code [账期日 00:00, 次日 00:00)}；</li>
 *   <li><b>不建唯一键</b>（作废后同渠道同账期要能重建），唯一性由 {@link #rejectDuplicate} 现查。</li>
 * </ol>
 */
@Service
public class ReconService {

    /** 0 待处理：有未处理差异。 */
    public static final int STATUS_PENDING = 0;

    /** 1 已平账：零差异。 */
    public static final int STATUS_BALANCED = 1;

    /** 2 已处理完：差异全部处理或忽略。 */
    public static final int STATUS_HANDLED = 2;

    /** 9 已作废。 */
    public static final int STATUS_VOID = 9;

    /** 来源：模拟生成。 */
    public static final int SOURCE_MOCK = 1;

    /** 来源：CSV 导入。 */
    public static final int SOURCE_IMPORT = 2;

    /** 差异：渠道独有。 */
    public static final int DIFF_CHANNEL_ONLY = 1;

    /** 差异：库内独有。 */
    public static final int DIFF_LOCAL_ONLY = 2;

    /** 差异：金额不符。 */
    public static final int DIFF_AMOUNT_MISMATCH = 3;

    /** 差异：待处理。 */
    public static final int DIFF_PENDING = 0;

    /** 差异：已处理。 */
    public static final int DIFF_HANDLED = 1;

    /** 差异：已忽略。 */
    public static final int DIFF_IGNORED = 2;

    /** CSV 四列（顺序无关，按表头定位）。 */
    private static final List<String> CSV_COLUMNS = List.of("outTradeNo", "channelTradeNo", "amount", "paidAt");

    /** 差异导出的 11 列，顺序不可变。 */
    private static final List<String> EXPORT_HEADERS = List.of(
            "reconNo", "channel", "reconDate", "diffType", "diffTypeLabel", "payNo", "orderNo",
            "channelTradeNo", "localAmount", "channelAmount", "diffAmount");

    /** 单次对账与单次导出的上限，与导出中心同口径。 */
    private static final int MAX_ROWS = 5000;

    /** 对账单文件上限 2MB。 */
    private static final long MAX_FILE_BYTES = 2L * 1024 * 1024;

    private static final int REMARK_MAX = 200;

    private static final int DEFAULT_PAGE_SIZE = 20;

    private static final int SCALE_AMOUNT = 2;

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final DateTimeFormatter DATE_ONLY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final ReconBatchMapper reconBatchMapper;
    private final ReconDiffMapper reconDiffMapper;
    private final PayRecordMapper payRecordMapper;
    private final List<ReconChannel> channels;
    private final CsvCodec csvCodec;

    public ReconService(ReconBatchMapper reconBatchMapper,
                        ReconDiffMapper reconDiffMapper,
                        PayRecordMapper payRecordMapper,
                        List<ReconChannel> channels,
                        CsvCodec csvCodec) {
        this.reconBatchMapper = reconBatchMapper;
        this.reconDiffMapper = reconDiffMapper;
        this.payRecordMapper = payRecordMapper;
        this.channels = channels == null ? List.of() : channels;
        this.csvCodec = csvCodec;
    }

    /**
     * 执行对账：拉渠道账单 → 与库内成功支付单逐笔比对 → 落批次与差异。
     *
     * <p>渠道未配置账单下载时直接报业务错误，不假装成功——宁可对不了账，也不能给一张假单据。
     */
    @Transactional(rollbackFor = Exception.class)
    public ReconBatchDetailView run(ReconRunRequest request, String operator) {
        String channel = normalizeChannel(request.getChannel());
        LocalDate date = validateDate(request.getReconDate());
        String remark = trimToNull(request.getRemark());
        checkRemark(remark);
        ReconChannel reconChannel = channelOf(channel);
        List<ReconChannel.LocalBill> local = loadLocal(channel, date);
        List<ReconChannel.BillLine> lines = reconChannel.billOf(
                new ReconChannel.BillQuery(channel, date, MockReconChannel.parseInject(request.getInject())), local);
        return execute(channel, date, SOURCE_MOCK, remark, operator, local, lines);
    }

    /**
     * 导入渠道对账单 CSV 并对账（真实渠道的标准姿势，mock 也可用来复核）。
     *
     * <p>表头固定四列 {@code outTradeNo,channelTradeNo,amount,paidAt}（顺序无关），
     * {@code paidAt} 可空、支持 {@code yyyy-MM-dd HH:mm:ss} 或 {@code yyyy-MM-dd}。
     */
    @Transactional(rollbackFor = Exception.class)
    public ReconBatchDetailView importCsv(String channel, LocalDate reconDate, String remark,
                                           byte[] content, String operator) {
        String normalized = normalizeChannel(channel);
        LocalDate date = validateDate(reconDate);
        String note = trimToNull(remark);
        checkRemark(note);
        List<ReconChannel.BillLine> lines = parseBill(content);
        List<ReconChannel.LocalBill> local = loadLocal(normalized, date);
        return execute(normalized, date, SOURCE_IMPORT, note, operator, local, lines);
    }

    /** 批次列表：按渠道/状态/账期筛选，最近的账期在前，同账期按批次倒序。 */
    public PageResult<ReconBatchView> page(String channel, Integer status, LocalDate from, LocalDate to,
                                           long pageNo, long pageSize) {
        // 只有真的传了渠道才归一化：normalizeChannel 会在空值时抛业务错误，不能无条件求值
        String channelFilter = channel == null || channel.isBlank() ? null : normalizeChannel(channel);
        LambdaQueryWrapper<ReconBatch> wrapper = new LambdaQueryWrapper<ReconBatch>()
                .eq(channelFilter != null, ReconBatch::getChannel, channelFilter)
                .eq(status != null, ReconBatch::getStatus, status)
                .ge(from != null, ReconBatch::getReconDate, from)
                .le(to != null, ReconBatch::getReconDate, to)
                .orderByDesc(ReconBatch::getReconDate)
                .orderByDesc(ReconBatch::getId);
        Page<ReconBatch> page = reconBatchMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                wrapper);
        List<ReconBatchView> records = page.getRecords().stream().map(ReconBatchView::of).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /** 批次详情：汇总 + 按类型分布 + 待处理/总差异笔数。 */
    public ReconBatchDetailView detail(Long id) {
        ReconBatch batch = requireBatch(id);
        List<ReconBatchDetailView.TypeCount> byType = reconDiffMapper.countByType(id).stream()
                .map(count -> new ReconBatchDetailView.TypeCount(
                        count.diffType(), ReconDiffView.typeLabelOf(count.diffType()),
                        count.total(), count.pending() == null ? 0L : count.pending()))
                .toList();
        long pending = byType.stream().mapToLong(ReconBatchDetailView.TypeCount::pending).sum();
        long total = byType.stream().mapToLong(ReconBatchDetailView.TypeCount::total).sum();
        return new ReconBatchDetailView(ReconBatchView.of(batch), byType, pending, total);
    }

    /** 差异列表：按类型与处理状态筛选，按 id 升序（与对账输出顺序一致）。 */
    public PageResult<ReconDiffView> diffs(Long batchId, Integer diffType, Integer status,
                                           long pageNo, long pageSize) {
        requireBatch(batchId);
        LambdaQueryWrapper<ReconDiff> wrapper = new LambdaQueryWrapper<ReconDiff>()
                .eq(ReconDiff::getBatchId, batchId)
                .eq(diffType != null, ReconDiff::getDiffType, diffType)
                .eq(status != null, ReconDiff::getStatus, status)
                .orderByAsc(ReconDiff::getId);
        Page<ReconDiff> page = reconDiffMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                wrapper);
        List<ReconDiffView> records = page.getRecords().stream().map(ReconDiffView::of).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /**
     * 处理差异：{@code 0 → 1 已处理 / 0 → 2 忽略} 条件更新，抢不到流转权就按现值报错。
     *
     * <p>写完差异再看批次是否已无待处理：是则把批次 {@code 0 → 2}，只推进状态、不动任何汇总金额。
     */
    @Transactional(rollbackFor = Exception.class)
    public ReconDiffView handle(Long diffId, int action, String remark, String operator) {
        ReconDiff diff = requireDiff(diffId);
        int target = action == DIFF_IGNORED ? DIFF_IGNORED : DIFF_HANDLED;
        String note = trimToNull(remark);
        checkRemark(note);
        int rows = reconDiffMapper.update(null, new LambdaUpdateWrapper<ReconDiff>()
                .eq(ReconDiff::getId, diffId)
                .eq(ReconDiff::getStatus, DIFF_PENDING)
                .set(ReconDiff::getStatus, target)
                .set(ReconDiff::getHandledBy, operator)
                .set(ReconDiff::getHandledAt, LocalDateTime.now())
                .set(note != null, ReconDiff::getRemark, note));
        if (rows == 0) {
            ReconDiff latest = requireDiff(diffId);
            throw new BizException("该差异已是「" + ReconDiffView.statusLabelOf(latest.getStatus())
                    + "」，请刷新后重试");
        }
        long pending = reconDiffMapper.selectCount(new LambdaQueryWrapper<ReconDiff>()
                .eq(ReconDiff::getBatchId, diff.getBatchId())
                .eq(ReconDiff::getStatus, DIFF_PENDING));
        if (pending == 0) {
            reconBatchMapper.update(null, new LambdaUpdateWrapper<ReconBatch>()
                    .eq(ReconBatch::getId, diff.getBatchId())
                    .eq(ReconBatch::getStatus, STATUS_PENDING)
                    .set(ReconBatch::getStatus, STATUS_HANDLED));
        }
        return ReconDiffView.of(requireDiff(diffId));
    }

    /** 作废批次：{@code 0/1/2 → 9} 条件更新，作废后同渠道同账期可重新对账。 */
    @Transactional(rollbackFor = Exception.class)
    public ReconBatchView voidOne(Long id, String remark, String operator) {
        ReconBatch batch = requireBatch(id);
        if (Integer.valueOf(STATUS_VOID).equals(batch.getStatus())) {
            throw new BizException("该批次已作废，无需重复操作");
        }
        String note = trimToNull(remark);
        checkRemark(note);
        int rows = reconBatchMapper.update(null, new LambdaUpdateWrapper<ReconBatch>()
                .eq(ReconBatch::getId, id)
                .in(ReconBatch::getStatus, STATUS_PENDING, STATUS_BALANCED, STATUS_HANDLED)
                .set(ReconBatch::getStatus, STATUS_VOID)
                .set(ReconBatch::getVoidedBy, operator)
                .set(ReconBatch::getVoidedAt, LocalDateTime.now())
                .set(note != null, ReconBatch::getRemark, note));
        if (rows == 0) {
            throw new BizException("批次状态已变化，请刷新后重试");
        }
        return ReconBatchView.of(requireBatch(id));
    }

    /** 差异 CSV：11 列固定，带 UTF-8 BOM，一次性给全（超上限报业务错误而不是截断）。 */
    public byte[] exportDiffs(Long batchId) {
        ReconBatch batch = requireBatch(batchId);
        List<ReconDiff> diffs = reconDiffMapper.selectList(new LambdaQueryWrapper<ReconDiff>()
                .eq(ReconDiff::getBatchId, batchId)
                .orderByAsc(ReconDiff::getId));
        if (diffs.size() > MAX_ROWS) {
            throw new BizException("差异超过 " + MAX_ROWS + " 行，请先用筛选缩小范围");
        }
        List<List<String>> rows = new ArrayList<>();
        rows.add(EXPORT_HEADERS);
        for (ReconDiff diff : diffs) {
            List<String> row = new ArrayList<>();
            row.add(nvl(batch.getReconNo()));
            row.add(nvl(batch.getChannel()));
            row.add(batch.getReconDate() == null ? "" : batch.getReconDate().toString());
            row.add(String.valueOf(diff.getDiffType()));
            row.add(ReconDiffView.typeLabelOf(diff.getDiffType()));
            row.add(nvl(diff.getPayNo()));
            row.add(nvl(diff.getOrderNo()));
            row.add(nvl(diff.getChannelTradeNo()));
            row.add(moneyText(diff.getLocalAmount()));
            row.add(moneyText(diff.getChannelAmount()));
            row.add(moneyText(diff.getDiffAmount()));
            rows.add(row);
        }
        return (CsvCodec.BOM + csvCodec.build(rows)).getBytes(StandardCharsets.UTF_8);
    }

    // ---------- 内部 ----------

    private ReconBatchDetailView execute(String channel, LocalDate date, int source, String remark,
                                         String operator, List<ReconChannel.LocalBill> local,
                                         List<ReconChannel.BillLine> channelLines) {
        rejectDuplicate(channel, date);
        validateBillLines(channelLines);
        Comparison comparison = compare(local, channelLines);
        ReconBatch batch = new ReconBatch();
        batch.setReconNo(nextReconNo());
        batch.setChannel(channel);
        batch.setReconDate(date);
        batch.setSource(source);
        batch.setLocalCount(local.size());
        batch.setLocalAmount(sumLocal(local));
        batch.setChannelCount(channelLines.size());
        batch.setChannelAmount(sumChannel(channelLines));
        batch.setMatchedCount(comparison.matchedCount());
        batch.setDiffCount(comparison.diffs().size());
        batch.setDiffAmount(comparison.diffAmount());
        batch.setStatus(comparison.diffs().isEmpty() ? STATUS_BALANCED : STATUS_PENDING);
        batch.setOperatedBy(operator);
        batch.setOperatedAt(LocalDateTime.now());
        batch.setRemark(remark);
        reconBatchMapper.insert(batch);
        for (ReconDiff diff : comparison.diffs()) {
            diff.setBatchId(batch.getId());
            reconDiffMapper.insert(diff);
        }
        return detail(batch.getId());
    }

    /**
     * 逐笔比对：以两边商户单号并集遍历（TreeSet 保证输出稳定）。
     *
     * <p>不变量：{@code matched + diffs.size() = 并集}，并集 = 库内 ∪ 渠道（按商户单号去重）；
     * 注意「并集 = 库内 + 渠道 - 两边都有的单号数」，扣的是交集，不是 matched——金额不符的单号
     * 两边都有但不属于 matched。
     */
    private Comparison compare(List<ReconChannel.LocalBill> local, List<ReconChannel.BillLine> channelLines) {
        Map<String, ReconChannel.LocalBill> localMap = new TreeMap<>();
        for (ReconChannel.LocalBill bill : local) {
            localMap.put(bill.payNo(), bill);
        }
        Map<String, ReconChannel.BillLine> channelMap = new TreeMap<>();
        for (ReconChannel.BillLine line : channelLines) {
            channelMap.put(line.outTradeNo(), line);
        }
        Set<String> keys = new TreeSet<>(localMap.keySet());
        keys.addAll(channelMap.keySet());

        List<ReconDiff> diffs = new ArrayList<>();
        int matched = 0;
        BigDecimal diffAmount = BigDecimal.ZERO;
        for (String key : keys) {
            ReconChannel.LocalBill bill = localMap.get(key);
            ReconChannel.BillLine line = channelMap.get(key);
            if (bill == null) {
                diffs.add(diff(null, null, line, DIFF_CHANNEL_ONLY, BigDecimal.ZERO, money(line.amount())));
            } else if (line == null) {
                diffs.add(diff(bill.payNo(), bill.orderNo(), null, DIFF_LOCAL_ONLY, money(bill.amount()),
                        BigDecimal.ZERO));
            } else if (money(bill.amount()).compareTo(money(line.amount())) != 0) {
                diffs.add(diff(bill.payNo(), bill.orderNo(), line, DIFF_AMOUNT_MISMATCH,
                        money(bill.amount()), money(line.amount())));
            } else {
                matched++;
            }
        }
        for (ReconDiff diff : diffs) {
            diffAmount = diffAmount.add(diff.getDiffAmount().abs());
        }
        return new Comparison(matched, diffs, money(diffAmount));
    }

    private ReconDiff diff(String payNo, String orderNo, ReconChannel.BillLine channelLine, int type,
                           BigDecimal localAmount, BigDecimal channelAmount) {
        ReconDiff diff = new ReconDiff();
        diff.setDiffType(type);
        diff.setPayNo(payNo);
        diff.setOrderNo(orderNo);
        diff.setChannelTradeNo(channelLine == null ? null : channelLine.channelTradeNo());
        diff.setLocalAmount(money(localAmount));
        diff.setChannelAmount(money(channelAmount));
        diff.setDiffAmount(money(channelAmount).subtract(money(localAmount)).setScale(SCALE_AMOUNT,
                RoundingMode.HALF_UP));
        diff.setStatus(DIFF_PENDING);
        return diff;
    }

    /** 库内侧：只读查询成功支付单，转成渠道账单对得上的最小结构。 */
    private List<ReconChannel.LocalBill> loadLocal(String channel, LocalDate date) {
        List<PayRecord> records = payRecordMapper.selectSuccessForRecon(channel,
                date.atStartOfDay(), date.plusDays(1).atStartOfDay());
        List<ReconChannel.LocalBill> bills = new ArrayList<>(records.size());
        for (PayRecord record : records) {
            bills.add(new ReconChannel.LocalBill(record.getPayNo(), record.getOrderNo(),
                    money(record.getAmount()), record.getPayTime()));
        }
        return bills;
    }

    private BigDecimal sumLocal(List<ReconChannel.LocalBill> local) {
        BigDecimal sum = BigDecimal.ZERO;
        for (ReconChannel.LocalBill bill : local) {
            sum = sum.add(money(bill.amount()));
        }
        return money(sum);
    }

    private BigDecimal sumChannel(List<ReconChannel.BillLine> lines) {
        BigDecimal sum = BigDecimal.ZERO;
        for (ReconChannel.BillLine line : lines) {
            sum = sum.add(money(line.amount()));
        }
        return money(sum);
    }

    private void validateBillLines(List<ReconChannel.BillLine> lines) {
        for (int i = 0; i < lines.size(); i++) {
            ReconChannel.BillLine line = lines.get(i);
            if (line.outTradeNo() == null || line.outTradeNo().isBlank()) {
                throw new BizException("渠道账单第 " + (i + 1) + " 笔缺少商户单号");
            }
            if (line.amount() == null) {
                throw new BizException("渠道账单第 " + (i + 1) + " 笔缺少金额");
            }
        }
    }

    /** CSV 解析：表头定位、逐行校验行号从 2 起（表头占第 1 行）。 */
    private List<ReconChannel.BillLine> parseBill(byte[] content) {
        if (content == null || content.length == 0) {
            throw new BizException("对账单文件为空");
        }
        if (content.length > MAX_FILE_BYTES) {
            throw new BizException("对账单文件不能超过 2MB");
        }
        List<List<String>> rows = csvCodec.parse(new String(content, StandardCharsets.UTF_8));
        if (rows.isEmpty()) {
            throw new BizException("对账单文件为空");
        }
        Map<String, Integer> index = headerIndex(rows.get(0));
        List<List<String>> dataRows = rows.subList(1, rows.size());
        if (dataRows.size() > MAX_ROWS) {
            throw new BizException("对账单最多 " + MAX_ROWS + " 行");
        }
        List<ReconChannel.BillLine> lines = new ArrayList<>(dataRows.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < dataRows.size(); i++) {
            int lineNo = i + 2;
            List<String> row = dataRows.get(i);
            String outTradeNo = cell(row, index.get("outTradeNo"));
            if (outTradeNo.isBlank()) {
                throw new BizException("第 " + lineNo + " 行商户单号为空");
            }
            if (!seen.add(outTradeNo)) {
                throw new BizException("第 " + lineNo + " 行商户单号 " + outTradeNo + " 重复");
            }
            String amountText = cell(row, index.get("amount"));
            BigDecimal amount;
            try {
                amount = new BigDecimal(amountText);
            } catch (NumberFormatException e) {
                throw new BizException("第 " + lineNo + " 行金额格式不正确");
            }
            if (amount.signum() < 0) {
                throw new BizException("第 " + lineNo + " 行金额不能为负");
            }
            lines.add(new ReconChannel.BillLine(outTradeNo, blankToNull(cell(row, index.get("channelTradeNo"))),
                    money(amount), parsePaidAt(cell(row, index.get("paidAt")), lineNo)));
        }
        return lines;
    }

    private Map<String, Integer> headerIndex(List<String> header) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            index.putIfAbsent(header.get(i) == null ? "" : header.get(i).trim(), i);
        }
        for (String column : CSV_COLUMNS) {
            if (!index.containsKey(column)) {
                throw new BizException("对账单表头必须包含 outTradeNo,channelTradeNo,amount,paidAt");
            }
        }
        return index;
    }

    private LocalDateTime parsePaidAt(String text, int lineNo) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.trim(), DATE_TIME);
        } catch (DateTimeParseException ignored) {
            // 渠道对账单常见只给日期，补 00:00 处理
        }
        try {
            return LocalDate.parse(text.trim(), DATE_ONLY).atStartOfDay();
        } catch (DateTimeParseException e) {
            throw new BizException("第 " + lineNo + " 行支付时间格式不正确（yyyy-MM-dd HH:mm:ss）");
        }
    }

    private static String cell(List<String> row, int index) {
        return index < row.size() && row.get(index) != null ? row.get(index).trim() : "";
    }

    private ReconChannel channelOf(String channel) {
        for (ReconChannel candidate : channels) {
            if (candidate.supports(channel)) {
                return candidate;
            }
        }
        throw new BizException("渠道「" + channel + "」的对账单下载未配置，请改用 CSV 导入");
    }

    private String normalizeChannel(String channel) {
        String normalized = channel == null ? "" : channel.trim().toLowerCase();
        if (normalized.isEmpty()) {
            throw new BizException("支付渠道不能为空");
        }
        if (normalized.length() > 16) {
            throw new BizException("支付渠道最多 16 字符");
        }
        return normalized;
    }

    private LocalDate validateDate(LocalDate date) {
        if (date == null) {
            throw new BizException("账期日不能为空");
        }
        if (date.isAfter(LocalDate.now())) {
            throw new BizException("账期日不能晚于今天");
        }
        return date;
    }

    private void rejectDuplicate(String channel, LocalDate date) {
        ReconBatch conflict = reconBatchMapper.selectOne(new LambdaQueryWrapper<ReconBatch>()
                .eq(ReconBatch::getChannel, channel)
                .eq(ReconBatch::getReconDate, date)
                .ne(ReconBatch::getStatus, STATUS_VOID)
                .orderByAsc(ReconBatch::getId)
                .last("LIMIT 1"));
        if (conflict != null) {
            throw new BizException("该渠道 " + date + " 已对账（" + conflict.getReconNo()
                    + "），如需重对请先作废该批次");
        }
    }

    private ReconBatch requireBatch(Long id) {
        ReconBatch batch = id == null ? null : reconBatchMapper.selectById(id);
        if (batch == null) {
            throw new BizException("对账批次不存在");
        }
        return batch;
    }

    private ReconDiff requireDiff(Long id) {
        ReconDiff diff = id == null ? null : reconDiffMapper.selectById(id);
        if (diff == null) {
            throw new BizException("对账差异不存在");
        }
        return diff;
    }

    /** 单号：{@code RC + yyyyMMdd（生成日）+ 6 位当日序号}，撞号顺延（同结算单的做法）。 */
    private String nextReconNo() {
        String prefix = "RC" + LocalDate.now().format(DAY);
        long seq = reconBatchMapper.selectCount(new LambdaQueryWrapper<ReconBatch>()
                .likeRight(ReconBatch::getReconNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            long used = reconBatchMapper.selectCount(new LambdaQueryWrapper<ReconBatch>()
                    .eq(ReconBatch::getReconNo, candidate));
            if (used == 0) {
                return candidate;
            }
        }
        throw new BizException("对账单号生成失败，请重试");
    }

    private void checkRemark(String remark) {
        if (remark != null && remark.length() > REMARK_MAX) {
            throw new BizException("备注最多 " + REMARK_MAX + " 字");
        }
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);
    }

    private static String moneyText(BigDecimal value) {
        return money(value).toPlainString();
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 比对结果。
     *
     * @param matchedCount 两边都有且金额一致的笔数
     * @param diffs        差异明细（按商户单号升序）
     * @param diffAmount   差异金额绝对值之和
     */
    private record Comparison(int matchedCount, List<ReconDiff> diffs, BigDecimal diffAmount) {
    }
}

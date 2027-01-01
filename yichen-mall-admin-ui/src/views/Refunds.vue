<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>售后与退款</h1>
        <p>
          仅退款：同意即原路退款并回补库存；退货退款：同意后等买家寄回，确认收货才退款；
          换货：同样寄回，收货后填补发物流；更贵的规格买家先补差价，再补发
        </p>
      </div>
      <div class="head-buttons">
        <el-button :icon="Timer" @click="timeoutVisible = true">超时清理</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <!-- 售后原因运营（M28） -->
    <div class="reason-panel">
      <div class="reason-panel-head">
        <div>
          <h2>售后原因分布</h2>
          <p>按申请时间统计，条形宽度为件数占比；点条形可直接筛选，汇总永远是全店口径</p>
        </div>
        <div class="reason-panel-actions">
          <el-button
            v-if="query.reasonCode"
            link
            type="primary"
            :icon="Close"
            @click="pickReason(query.reasonCode)"
            >清除原因筛选</el-button
          >
          <el-radio-group v-model="summaryDays" size="small" @change="loadSummary">
            <el-radio-button :value="7">近 7 天</el-radio-button>
            <el-radio-button :value="30">近 30 天</el-radio-button>
          </el-radio-group>
        </div>
      </div>

      <div class="reason-cards">
        <div class="reason-card">
          <span>售后单数</span>
          <strong>{{ summaryCard.count }}</strong>
          <small>{{ summaryCard.typeText }}</small>
        </div>
        <div class="reason-card">
          <span>申请件数</span>
          <strong>{{ summaryCard.quantity }}</strong>
          <small>按明细件数求和</small>
        </div>
        <div class="reason-card">
          <span>申请金额</span>
          <strong class="amount">¥{{ formatAmount(summaryCard.amount) }}</strong>
          <small>换货恒为 0</small>
        </div>
        <div class="reason-card">
          <span>未分类</span>
          <strong>{{ summaryCard.unclassifiedCount }}</strong>
          <small>字典上线前的自由文本单</small>
        </div>
      </div>

      <div v-if="reasonBars.length" class="reason-bars">
        <button
          v-for="row in reasonBars"
          :key="row.code || row.name"
          class="reason-bar"
          :class="{ active: query.reasonCode === row.code }"
          @click="pickReason(row.code)"
        >
          <span class="bar-label" :title="row.name">{{ row.name }}</span>
          <span class="bar-track"><i :style="{ width: row.width }" /></span>
          <span class="bar-meta">{{ row.count }} 单 · 占比 {{ formatShare(row.share) }}</span>
        </button>
        <button
          v-if="summaryCard.unclassifiedCount > 0"
          class="reason-bar"
          :class="{ active: query.reasonCode === UNCLASSIFIED_CODE }"
          @click="pickReason(UNCLASSIFIED_CODE)"
        >
          <span class="bar-label muted-label">未分类（历史单）</span>
          <span class="bar-track"
            ><i class="unclassified" :style="{ width: unclassifiedWidth }"
          /></span>
          <span class="bar-meta">{{ summaryCard.unclassifiedCount }} 单</span>
        </button>
      </div>
      <p v-else class="reason-empty">近 {{ summaryDays }} 天没有售后单，条形图暂时是空的</p>
    </div>

    <!-- 概览 -->
    <div class="stat-grid">
      <div
        v-for="s in overview"
        :key="s.label"
        class="stat-box"
        :style="{ '--c': s.color }"
        @click="setFilter(s.status)"
      >
        <div class="stat-box-icon">
          <el-icon><component :is="s.icon" /></el-icon>
        </div>
        <div>
          <span>{{ s.label }}</span><strong>{{ s.value }}</strong>
        </div>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head order-head">
        <div class="status-tabs">
          <el-radio-group v-model="tabStatus" @change="onTabChange">
            <el-radio-button :value="-1">全部</el-radio-button>
            <el-radio-button :value="0">待审核</el-radio-button>
            <el-radio-button :value="4">待退货</el-radio-button>
            <el-radio-button :value="5">待收货</el-radio-button>
            <el-radio-button :value="8">待补款</el-radio-button>
            <el-radio-button :value="6">待补发</el-radio-button>
            <el-radio-button :value="7">换货完成</el-radio-button>
            <el-radio-button :value="1">已退款</el-radio-button>
            <el-radio-button :value="2">已拒绝</el-radio-button>
            <el-radio-button :value="3">已撤销</el-radio-button>
            <el-radio-button :value="9">超时关闭</el-radio-button>
          </el-radio-group>
        </div>
        <div class="head-right">
          <el-select
            v-model="query.type"
            placeholder="全部类型"
            clearable
            class="type-select"
            @change="doSearch"
          >
            <el-option label="仅退款" :value="1" />
            <el-option label="退货退款" :value="2" />
            <el-option label="换货" :value="3" />
          </el-select>
          <el-select
            v-model="query.reasonCode"
            placeholder="全部原因"
            clearable
            filterable
            class="reason-select"
            @change="doSearch"
          >
            <el-option
              v-for="opt in reasonOptions"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
          <el-input
            v-model="query.orderNo"
            placeholder="按订单号过滤"
            clearable
            :prefix-icon="Search"
            class="order-search"
            @keyup.enter="doSearch"
          />
          <span class="head-note">共 {{ total }} 单</span>
        </div>
      </div>

      <div class="table-body">
        <el-table
          ref="tableRef"
          v-loading="loading"
          :data="records"
          row-key="id"
          empty-text="该状态下暂无售后单"
          @selection-change="onSelectionChange"
        >
          <el-table-column type="selection" width="44" :selectable="selectableRow" />
          <el-table-column label="售后单" min-width="208">
            <template #default="{ row }">
              <div class="cell-stack">
                <span class="no-line">
                  <span class="yc-mono strong">{{ row.refundNo }}</span>
                  <el-tag
                    size="small"
                    :type="row.type === 1 ? 'info' : 'warning'"
                    effect="plain"
                    class="type-tag"
                    >{{ refundTypeText(row.type) }}</el-tag
                  >
                </span>
                <small>订单 {{ row.orderNo }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="商品" width="108">
            <template #default="{ row }">
              <div class="cell-stack">
                <span>{{ row.itemCount || 0 }} 种 · {{ row.quantityTotal || 0 }} 件</span>
                <small v-if="row.exchangeSummary" class="clamp">{{ row.exchangeSummary }}</small>
                <small v-if="isReturnRefund(row.type) && row.returnTrackingNo" class="yc-mono">{{
                  row.returnTrackingNo
                }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="售后金额" width="104">
            <template #default="{ row }">
              <div v-if="isExchangeRefund(row.type)" class="cell-stack">
                <span class="muted">换货 · 0 元</span>
                <small
                  v-if="row.diffAmount"
                  :class="row.diffDirection === 2 ? 'supplement' : 'diff'"
                  >{{ row.diffDirection === 2 ? '补' : '退' }}差价 ¥{{
                    formatAmount(row.diffAmount)
                  }}</small
                >
              </div>
              <strong v-else class="amount">¥{{ formatAmount(row.amount) }}</strong>
            </template>
          </el-table-column>
          <el-table-column label="原因" min-width="120">
            <template #default="{ row }">
              <div class="cell-stack">
                <span>{{ row.reason }}</span>
                <small v-if="row.reasonCode" class="yc-mono">{{ row.reasonCode }}</small>
                <small v-if="row.description" class="clamp">{{ row.description }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="112">
            <template #default="{ row }">
              <span class="status-pill" :class="refundStatusDot(row.status)">
                <i class="yc-dot" :class="refundStatusDot(row.status)" />{{
                  refundStatusText(row.status)
                }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="申请时间" min-width="146">
            <template #default="{ row }"
              ><span class="muted">{{ dt(row.applyTime) }}</span></template
            >
          </el-table-column>
          <el-table-column label="操作" width="248" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row)">详情</el-button>
              <el-tooltip
                v-if="isReturnRefund(row.type)"
                :disabled="!!row.returnTrackingNo"
                content="买家未填退货单号"
                placement="top"
              >
                <span class="trace-entry">
                  <el-button
                    link
                    type="primary"
                    :disabled="!row.returnTrackingNo"
                    @click="openReturnTrace(row)"
                    >退货轨迹</el-button
                  >
                </span>
              </el-tooltip>
              <template v-if="canAuditRefund(row.status)">
                <el-button link type="success" @click="doApprove(row)">同意</el-button>
                <el-button link type="danger" @click="doReject(row)">拒绝</el-button>
              </template>
              <template v-if="canReceiveRefund(row.status)">
                <el-button link type="success" @click="doReceive(row)">确认收货</el-button>
              </template>
              <template v-if="canReshipRefund(row.status)">
                <el-button link type="success" @click="openReship(row)">补发</el-button>
              </template>
              <template v-if="canCollectOffline(row.status)">
                <el-button link type="warning" @click="openOffline(row)">线下收款</el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="batchAction && selected.length" class="batch-bar">
          <span class="batch-count">已选 <b>{{ selected.length }}</b> 单</span>
          <span v-if="batchAction === 'approve'" class="batch-amount">
            合计退款 ¥{{ formatAmount(batchTotal) }}
          </span>
          <span class="batch-hint">同一批只处理当前页签的状态，已被别人处理的单会记为「跳过」</span>
          <div class="batch-actions">
            <el-button size="small" @click="clearSelection">取消选择</el-button>
            <el-button
              v-if="batchAction === 'approve'"
              size="small"
              type="danger"
              plain
              :disabled="batchSubmitting"
              @click="openBatchReject"
              >批量拒绝</el-button
            >
            <el-button
              size="small"
              type="success"
              :loading="batchSubmitting"
              @click="doBatch"
              >{{ batchAction === 'receive' ? '批量确认收货' : '批量同意' }}</el-button
            >
          </div>
        </div>

        <div class="pager">
          <el-pagination
            v-model:current-page="query.pageNo"
            background
            layout="total, prev, pager, next"
            :total="total"
            :page-size="query.pageSize"
            @current-change="load"
          />
        </div>
      </div>
    </div>

    <!-- 批量处理结果 -->
    <el-dialog
      v-model="batchResultVisible"
      title="批量处理结果"
      width="480px"
      append-to-body
      @closed="onBatchResultClosed"
    >
      <div class="batch-nums">
        <div class="batch-num success">
          <strong>{{ batchResult?.succeeded ?? 0 }}</strong><span>成功</span>
        </div>
        <div class="batch-num warn">
          <strong>{{ batchResult?.skipped ?? 0 }}</strong><span>跳过</span>
        </div>
        <div class="batch-num danger">
          <strong>{{ batchResult?.failed ?? 0 }}</strong><span>失败</span>
        </div>
      </div>
      <p class="batch-summary">{{ batchSummaryText(batchResult) }}</p>
      <el-table :data="batchItems" size="small" max-height="300">
        <el-table-column label="售后单" min-width="170">
          <template #default="{ row }">
            <span class="yc-mono">{{ row.refundNo || '#' + row.id }}</span>
          </template>
        </el-table-column>
        <el-table-column label="结果" width="76">
          <template #default="{ row }">
            <el-tag size="small" :type="resultTone(row.result)" effect="plain">{{
              resultText(row.result)
            }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="message" label="说明" min-width="180" />
      </el-table>
      <template #footer>
        <el-button type="primary" @click="batchResultVisible = false">知道了</el-button>
      </template>
    </el-dialog>

    <!-- 售后单详情 -->
    <el-drawer v-model="detailVisible" title="售后单详情" size="620px" append-to-body>
      <template v-if="detail">
        <div class="detail-head">
          <div>
            <span class="yc-mono strong">{{ detail.refundNo }}</span>
            <p>
              订单 {{ detail.orderNo }} ·
              <el-tag size="small" :type="detail.type === 1 ? 'info' : 'warning'" effect="plain">{{
                refundTypeText(detail.type)
              }}</el-tag>
            </p>
          </div>
          <span class="status-pill" :class="refundStatusDot(detail.status)">
            <i class="yc-dot" :class="refundStatusDot(detail.status)" />{{
              refundStatusText(detail.status)
            }}
          </span>
        </div>

        <el-descriptions :column="2" border class="detail-desc">
          <el-descriptions-item label="售后金额">
            <span v-if="isExchangeRefund(detail.type)" class="muted">换货 · 无退款</span>
            <strong v-else class="amount">¥{{ formatAmount(detail.amount) }}</strong>
          </el-descriptions-item>
          <el-descriptions-item label="商品件数">
            {{ detail.itemCount || 0 }} 种 · {{ detail.quantityTotal || 0 }} 件
          </el-descriptions-item>
          <el-descriptions-item label="售后原因" :span="2">
            {{ detail.reason }}
            <span v-if="detail.reasonCode" class="yc-mono reason-code">{{
              detail.reasonCode
            }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="补充说明" :span="2">
            {{ detail.description || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="申请前订单状态">
            {{ orderStatusText(detail.orderStatusBefore) }}
          </el-descriptions-item>
          <el-descriptions-item label="申请时间">{{ dt(detail.applyTime) }}</el-descriptions-item>
          <el-descriptions-item label="审核时间">{{ dt(detail.auditTime) }}</el-descriptions-item>
          <template v-if="!isExchangeRefund(detail.type)">
            <el-descriptions-item label="退款到账">{{
              dt(detail.refundTime)
            }}</el-descriptions-item>
            <el-descriptions-item label="退款渠道">{{
              detail.channel || '—'
            }}</el-descriptions-item>
            <el-descriptions-item label="渠道退款号">
              <span class="yc-mono">{{ detail.channelRefundNo || '—' }}</span>
            </el-descriptions-item>
          </template>
          <el-descriptions-item label="审核人">{{ detail.operator || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.rejectReason" label="拒绝理由">
            {{ detail.rejectReason }}
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.closeTime" label="关闭时间">
            {{ dt(detail.closeTime) }}
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.closeReason" label="关闭原因" :span="2">
            <span class="close-reason">{{ detail.closeReason }}</span>
            <span class="muted close-note">额度已释放，未退款、未动库存</span>
          </el-descriptions-item>
          <template v-if="isReturnRefund(detail.type)">
            <el-descriptions-item label="退货物流" :span="2">
              {{ detail.returnCompany || '—' }}
              <span class="yc-mono">{{ detail.returnTrackingNo || '' }}</span>
              <el-button
                v-if="detail.returnTrackingNo"
                link
                type="primary"
                class="trace-inline"
                @click="openReturnTrace(detail)"
                >查看退货轨迹</el-button
              >
            </el-descriptions-item>
            <el-descriptions-item label="买家寄出">{{
              dt(detail.returnTime)
            }}</el-descriptions-item>
            <el-descriptions-item label="商家收货">{{
              dt(detail.receiveTime)
            }}</el-descriptions-item>
            <el-descriptions-item label="收货人">{{
              detail.receiveOperator || '—'
            }}</el-descriptions-item>
          </template>
          <template v-if="isExchangeRefund(detail.type)">
            <el-descriptions-item label="补发物流" :span="2">
              {{ detail.reshipCompany || '—' }}
              <span class="yc-mono">{{ detail.reshipTrackingNo || '' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="补发时间">{{
              dt(detail.reshipTime)
            }}</el-descriptions-item>
            <el-descriptions-item :label="detail.diffDirection === 2 ? '补差价' : '退差价'">
              <span
                v-if="detail.diffAmount"
                :class="detail.diffDirection === 2 ? 'supplement' : 'diff'"
                >¥{{ formatAmount(detail.diffAmount) }}</span
              >
              <span v-else class="muted">无</span>
            </el-descriptions-item>
            <el-descriptions-item :label="detail.diffDirection === 2 ? '补款状态' : '差价退款'">
              <span
                :class="{
                  supplement: detail.diffDirection === 2 && !detail.diffPay,
                  diff:
                    (detail.diffDirection === 2 && detail.diffPay?.status === 1) ||
                    (detail.diffDirection !== 2 && !!detail.diffRefundNo),
                  muted:
                    (detail.diffDirection !== 2 && !detail.diffRefundNo) ||
                    (detail.diffDirection === 2 && !detail.diffAmount),
                }"
                >{{ diffStatusText(detail) }}</span
              >
            </el-descriptions-item>
            <el-descriptions-item
              v-if="detail.diffDirection === 2 && detail.diffPayDeadline"
              label="补款截止"
            >
              {{ diffPayDeadlineText(detail) }}
            </el-descriptions-item>
          </template>
        </el-descriptions>

        <div class="section-title">售后明细</div>
        <el-table :data="detail.items || []" size="small">
          <el-table-column prop="skuName" label="商品规格" min-width="160" />
          <el-table-column v-if="isExchangeRefund(detail.type)" label="换为" min-width="120">
            <template #default="{ row }">{{ exchangeTargetText(row) }}</template>
          </el-table-column>
          <el-table-column label="单价(¥)" width="90">
            <template #default="{ row }">¥{{ formatAmount(row.skuPrice) }}</template>
          </el-table-column>
          <el-table-column v-if="isExchangeRefund(detail.type)" label="差价(¥)" width="92">
            <template #default="{ row }">
              <span v-if="itemDiffAmount(row) > 0" class="diff"
                >退 {{ formatAmount(itemDiffAmount(row)) }}</span
              >
              <span v-else-if="itemSupplementAmount(row) > 0" class="supplement"
                >补 {{ formatAmount(itemSupplementAmount(row)) }}</span
              >
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column prop="quantity" label="数量" width="62" />
          <el-table-column label="小计(¥)" width="90">
            <template #default="{ row }">
              <span v-if="isExchangeRefund(detail.type)" class="muted">换货</span>
              <b v-else>¥{{ formatAmount(row.amount) }}</b>
            </template>
          </el-table-column>
        </el-table>

        <div class="drawer-actions">
          <el-button
            v-if="canAuditRefund(detail.status)"
            type="success"
            :icon="CircleCheck"
            @click="doApprove(detail)"
            >{{
              isExchangeRefund(detail.type)
                ? '同意换货'
                : isReturnRefund(detail.type)
                  ? '同意退货'
                  : '同意退款'
            }}</el-button
          >
          <el-button
            v-if="canReceiveRefund(detail.status)"
            type="success"
            :icon="Box"
            @click="doReceive(detail)"
            >{{ isExchangeRefund(detail.type) ? '确认收货并待补发' : '确认收货并退款' }}</el-button
          >
          <el-button
            v-if="canCollectOffline(detail.status)"
            type="warning"
            :icon="Wallet"
            @click="openOffline(detail)"
            >标记线下已收款</el-button
          >
          <el-button
            v-if="canReshipRefund(detail.status)"
            type="success"
            :icon="Van"
            @click="openReship(detail)"
            >填补发物流</el-button
          >
          <el-button
            v-if="canRejectRefund(detail.status)"
            type="danger"
            plain
            :icon="CircleClose"
            @click="doReject(detail)"
            >{{ canReceiveRefund(detail.status) ? '验货不符拒绝' : '拒绝售后' }}</el-button
          >
          <el-button
            v-if="detail.orderNo"
            link
            type="primary"
            @click="router.push({ path: '/orders', query: { orderNo: detail.orderNo } })"
            >查看订单</el-button
          >
        </div>
      </template>
    </el-drawer>

    <!-- 线下已收补差价 -->
    <el-dialog v-model="offlineVisible" title="标记线下已收补款" width="460px" append-to-body>
      <p class="reship-hint">
        买家已通过转账 / 现金等方式补款
        <b class="supplement">¥{{ formatAmount(offlineTarget?.diffAmount) }}</b>
        ，确认后售后单转为「待商家补发」，可以继续填补发物流。
      </p>
      <el-form label-width="76px">
        <el-form-item label="收款备注">
          <el-input
            v-model="offlineNote"
            type="textarea"
            :rows="2"
            maxlength="200"
            show-word-limit
            placeholder="例如：微信转账 600 元，2026-12-20 11:30 到账"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="offlineVisible = false">取消</el-button>
        <el-button type="warning" :loading="offlineSubmitting" @click="doOffline"
          >确认已收款</el-button
        >
      </template>
    </el-dialog>

    <!-- 换货补发物流 -->
    <el-dialog v-model="reshipVisible" title="填写换货补发物流" width="460px" append-to-body>
      <p class="reship-hint">
        本次补发：<b>{{ reshipSummary(reshipTarget?.items) }}</b
        >。确认已收到买家退回的商品后填写补发物流，提交即完成换货；库存按补发规格扣减。
        <template v-if="reshipDiffText(reshipTarget?.items, reshipTarget?.diffDirection)">
          <br /><span :class="reshipTarget?.diffDirection === 2 ? 'supplement' : 'diff'"
            >{{ reshipDiffText(reshipTarget?.items, reshipTarget?.diffDirection)
            }}{{
              reshipTarget?.diffDirection === 2
                ? '，本次只补发不再收款。'
                : '，提交后原路退回买家。'
            }}</span
          >
        </template>
      </p>
      <el-form label-width="86px">
        <el-form-item label="快递公司">
          <el-select v-model="reshipCompany" style="width: 100%">
            <el-option v-for="c in RESHIP_COMPANIES" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="运单号">
          <el-input v-model="reshipTrackingNo" placeholder="至少 4 位，买家可在订单详情查看" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="reshipVisible = false">取消</el-button>
        <el-button type="success" :loading="reshipSubmitting" @click="doReship">确认补发</el-button>
      </template>
    </el-dialog>

    <!-- 退货物流轨迹（M38） -->
    <el-dialog v-model="returnTraceVisible" title="退货物流轨迹" width="520px" append-to-body>
      <div v-if="returnTraceLoading" class="trace-loading">正在加载退货轨迹…</div>
      <template v-else-if="returnTrace">
        <div class="trace-head">
          <div class="trace-head-main">
            <span class="trace-company">{{ returnTrace.company || '—' }}</span>
            <span class="yc-mono">{{ returnTrace.trackingNo || '—' }}</span>
            <span class="muted">{{ returnTrace.refundNo }}</span>
          </div>
          <div class="trace-head-actions">
            <span class="trace-pill" :class="String(returnTrace.statusCode || '').toLowerCase()">{{
              returnTrace.statusText
            }}</span>
            <el-button
              size="small"
              :loading="returnTraceSyncing"
              :disabled="returnTrace.received || !returnTrace.trackable"
              @click="syncReturnTrace"
              >刷新轨迹</el-button
            >
          </div>
        </div>
        <div v-if="returnTrace.nodes && returnTrace.nodes.length" class="trace-timeline">
          <div
            v-for="(node, i) in returnTrace.nodes"
            :key="node.nodeTime + node.statusCode"
            class="trace-node"
            :class="{ latest: i === 0 }"
          >
            <span class="trace-dot"></span>
            <div class="trace-node-body">
              <div class="trace-node-desc">{{ node.description }}</div>
              <div class="trace-node-meta">
                <span>{{ dt(node.nodeTime) }}</span>
                <span v-if="node.location">{{ node.location }}</span>
              </div>
            </div>
          </div>
        </div>
        <p v-else class="trace-loading">{{ returnTrace.statusText }}</p>
        <p class="trace-hint">
          {{
            returnTrace.received
              ? '商家已收货，退货轨迹不再更新'
              : returnTrace.trackable
                ? '读轨迹会自动同步，10 分钟内不重复拉取渠道'
                : '买家填写退货单号并寄出后才有轨迹'
          }}
        </p>
        <p class="trace-hint muted">
          买家寄出 {{ dt(returnTrace.returnTime) }} · 商家收货
          {{ dt(returnTrace.receiveTime) }}
        </p>
      </template>
    </el-dialog>

    <RefundTimeoutDrawer v-model="timeoutVisible" @closed="onTimeoutClosed" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Refresh,
  Search,
  CircleCheck,
  CircleClose,
  Wallet,
  Files,
  Checked,
  Box,
  Van,
  Close,
  Timer,
} from '@element-plus/icons-vue'
import { api, adminReturnTraces, adminSyncReturnTraces } from '../api'
import RefundTimeoutDrawer from '../components/RefundTimeoutDrawer.vue'
import { formatAmount } from '../utils/money'
import {
  allSucceeded,
  batchActionOf,
  batchAmountTotal,
  batchSummaryText,
  confirmText,
  idsOf,
  isSelectable,
  rejectReasonError,
  resultText,
  resultTone,
  sortResultItems,
  type BatchAction,
  type BatchResultPayload,
} from '../utils/refundBatch'
import { orderStatusText } from '../utils/orderStatus'
import {
  canAuditRefund,
  canCollectOffline,
  canReceiveRefund,
  canRejectRefund,
  canReshipRefund,
  diffPayDeadlineText,
  diffStatusText,
  exchangeTargetText,
  itemDiffAmount,
  itemSupplementAmount,
  reshipDiffText,
  reshipSummary,
  isExchangeRefund,
  isReturnRefund,
  refundStatusDot,
  refundStatusText,
  refundTypeText,
} from '../utils/refundStatus'
import {
  UNCLASSIFIED_CODE,
  buildReasonOptions,
  formatShare,
  reasonBarRows,
  summaryCards,
} from '../utils/refundReason'

/** 补发常用快递，和买家端退货物流保持同一套。 */
const RESHIP_COMPANIES = [
  '顺丰速运',
  '京东物流',
  '中通快递',
  '圆通速递',
  '韵达快递',
  '申通快递',
  '极兔速递',
  '邮政 EMS',
  '其他',
]

const router = useRouter()
const route = useRoute()
/** 从订单页点「售后 N 件」跳过来时带上订单号，直接过滤。 */
const initialOrderNo = String(route.query.orderNo || '')
const records = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({
  pageNo: 1,
  pageSize: 10,
  status: undefined as number | undefined,
  type: undefined as number | undefined,
  reasonCode: undefined as string | undefined,
  orderNo: initialOrderNo,
})
/** 原因区间汇总：默认近 30 天，切换只重拉汇总不动列表。 */
const summaryDays = ref(30)
const summary = ref<any>(null)
const reasonOptions = ref<{ label: string; value: string }[]>(buildReasonOptions([]))
const summaryCard = computed(() => summaryCards(summary.value))
const reasonBars = computed(() => reasonBarRows(summary.value?.byReason, 5))
/** 未分类条形的宽度：用它在总件数里的占比，避免与原因条视觉错位。 */
const unclassifiedWidth = computed(() => {
  const total = summaryCard.value.quantity
  if (!total) return '0%'
  const percent = (summaryCard.value.unclassifiedCount / total) * 100
  return `${Math.min(100, percent).toFixed(1)}%`
})
const tabStatus = ref(-1)
const tableRef = ref<any>(null)
const selected = ref<any[]>([])
const batchSubmitting = ref(false)
const batchResultVisible = ref(false)
const timeoutVisible = ref(false)
const batchResult = ref<BatchResultPayload | null>(null)
/** 当前页签唯一允许的批量动作；「全部」与其他页签不提供批量。 */
const batchAction = computed<BatchAction | null>(() => batchActionOf(tabStatus.value))
const batchTotal = computed(() => batchAmountTotal(selected.value))
const batchItems = computed(() => sortResultItems(batchResult.value?.items))
const overview = ref<any[]>([])
const detailVisible = ref(false)
const detail = ref<any>(null)
const reshipVisible = ref(false)
const reshipTarget = ref<any>(null)
const reshipCompany = ref(RESHIP_COMPANIES[0])
const reshipTrackingNo = ref('')
const reshipSubmitting = ref(false)
const offlineVisible = ref(false)
const offlineTarget = ref<any>(null)
const offlineNote = ref('')
const offlineSubmitting = ref(false)
/** 退货物流轨迹弹层（M38）：读接口自带懒同步，刷新按钮强制拉渠道。 */
const returnTraceVisible = ref(false)
const returnTraceLoading = ref(false)
const returnTraceSyncing = ref(false)
const returnTrace = ref<any>(null)

async function openReturnTrace(row: any) {
  returnTrace.value = null
  returnTraceVisible.value = true
  returnTraceLoading.value = true
  try {
    returnTrace.value = await adminReturnTraces(row.id)
  } catch {
    returnTraceVisible.value = false
  } finally {
    returnTraceLoading.value = false
  }
}

async function syncReturnTrace() {
  if (!returnTrace.value) return
  returnTraceSyncing.value = true
  try {
    const data: any = await adminSyncReturnTraces(returnTrace.value.refundId)
    returnTrace.value = data
    ElMessage.success(data?.added ? `已刷新，新增 ${data.added} 条节点` : '已刷新，暂无新节点')
  } catch {
    /* 错误提示由 api 拦截器统一弹出 */
  } finally {
    returnTraceSyncing.value = false
  }
}

async function countOf(status?: number) {
  const res: any = await api.get('/admin/refunds', {
    params: { pageNo: 1, pageSize: 1, status },
  })
  return Number(res.total || 0)
}

/** 超时清理执行完：刷新列表与 KPI（关闭的单会从「待买家退货」挪到「已超时关闭」）。 */
function onTimeoutClosed(count: number) {
  if (count > 0) {
    void load()
  }
}

function setFilter(status?: number) {
  tabStatus.value = status ?? -1
  query.status = status
  query.pageNo = 1
  load()
}

function onTabChange(v: string | number | boolean | undefined) {
  const status = Number(v ?? -1)
  query.status = status === -1 ? undefined : status
  query.pageNo = 1
  load()
}

function doSearch() {
  query.pageNo = 1
  load()
}

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/refunds', {
      params: {
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        status: query.status,
        type: query.type,
        reasonCode: query.reasonCode || undefined,
        orderNo: query.orderNo.trim() || undefined,
      },
    })
    records.value = data.records || []
    total.value = Number(data.total || 0)
    clearSelection()
    await Promise.all([loadSummary(), loadReasonOptions()])

    const counts = await Promise.all([
      countOf(),
      countOf(0),
      countOf(4),
      countOf(5),
      countOf(8),
      countOf(6),
      countOf(1),
      countOf(2),
      countOf(9),
    ])
    overview.value = [
      { label: '全部售后', value: counts[0], color: '#4f46e5', icon: Files, status: undefined },
      { label: '待审核', value: counts[1], color: '#f59e0b', icon: Wallet, status: 0 },
      { label: '待买家退货', value: counts[2], color: '#f59e0b', icon: Van, status: 4 },
      { label: '待商家收货', value: counts[3], color: '#0ea5e9', icon: Box, status: 5 },
      { label: '待买家补款', value: counts[4], color: '#f59e0b', icon: Wallet, status: 8 },
      { label: '待商家补发', value: counts[5], color: '#8b5cf6', icon: Van, status: 6 },
      { label: '已退款', value: counts[6], color: '#10b981', icon: Checked, status: 1 },
      { label: '已拒绝', value: counts[7], color: '#f43f5e', icon: CircleClose, status: 2 },
      { label: '已超时关闭', value: counts[8], color: '#64748b', icon: Timer, status: 9 },
    ]
  } finally {
    loading.value = false
  }
}

/** 后端返回 ISO 时间串（2026-12-18T14:08:15），列表里换成空格分隔更易读。 */
function dt(v: unknown) {
  if (v === null || v === undefined || v === '') return '—'
  return String(v).replace('T', ' ')
}

async function openDetail(row: any) {
  detail.value = await api.get(`/admin/refunds/${row.id}`)
  detailVisible.value = true
}

/** 表格多选：只有当前页签对应动作可处理的单才可勾。 */
function selectableRow(row: any) {
  return isSelectable(row.status)
}

function onSelectionChange(rows: any[]) {
  selected.value = rows
}

function clearSelection() {
  tableRef.value?.clearSelection()
  selected.value = []
}

/** 批量同意 / 批量确认收货：动作与状态一一对应，二次确认带单数与金额合计。 */
async function doBatch() {
  const action = batchAction.value
  if (!action || !selected.value.length || batchSubmitting.value) return
  const count = selected.value.length
  try {
    await ElMessageBox.confirm(confirmText(action, count, batchTotal.value), '批量处理售后', {
      confirmButtonText: '确认执行',
      cancelButtonText: '再看看',
      type: 'warning',
    })
  } catch {
    return
  }
  const path =
    action === 'receive' ? '/admin/refunds/batch/receive' : '/admin/refunds/batch/approve'
  await submitBatch(path, { ids: idsOf(selected.value) })
}

/** 批量拒绝：理由对整批生效，2~200 字，弹层内联校验；取消返回 null。 */
async function askRejectReason(): Promise<string | null> {
  try {
    const { value } = await ElMessageBox.prompt(
      `将拒绝 ${selected.value.length} 张售后单，理由会展示给买家（2~200 字）。`,
      '批量拒绝售后',
      {
        confirmButtonText: '确认拒绝',
        cancelButtonText: '取消',
        inputType: 'textarea',
        inputPlaceholder: '例如：商品已签收超过售后期限，不符合退款条件',
        inputValidator: (v: string) => rejectReasonError(v) || true,
      },
    )
    return String(value || '').trim()
  } catch {
    return null
  }
}

async function openBatchReject() {
  if (!selected.value.length || batchSubmitting.value) return
  const reason = await askRejectReason()
  if (reason === null) return
  await submitBatch('/admin/refunds/batch/reject', {
    ids: idsOf(selected.value),
    rejectReason: reason,
  })
}

async function submitBatch(path: string, body: Record<string, unknown>) {
  batchSubmitting.value = true
  try {
    const data: any = await api.post(path, body, { timeout: 30000 })
    batchResult.value = data
    batchResultVisible.value = true
    if (allSucceeded(data)) {
      ElMessage.success(`已处理 ${data.succeeded} 单`)
    }
  } finally {
    batchSubmitting.value = false
  }
}

/** 关掉结果弹层再刷新：不做乐观更新，一律以后端结果为准重拉。 */
function onBatchResultClosed() {
  batchResult.value = null
  load()
}

async function doApprove(row: any) {
  const isReturn = isReturnRefund(row.type)
  const isExchange = isExchangeRefund(row.type)
  await ElMessageBox.confirm(
    isExchange
      ? '同意换货？将转为「待买家退货」，买家寄回后你确认收货，再填补发物流即完成换货，全程不退款。'
      : isReturn
        ? `同意退货退款 ¥${formatAmount(row.amount)}？将转为「待买家退货」，买家寄回并填单号后等你收货确认才退款。`
        : `同意退款 ¥${formatAmount(row.amount)}？资金将原路退回，商品库存自动回补。`,
    isExchange ? '同意换货' : isReturn ? '同意退货' : '同意退款',
    { type: 'warning', confirmButtonText: '确认同意', cancelButtonText: '再想想' },
  )
  await api.post(`/admin/refunds/${row.id}/approve`)
  ElMessage.success(isReturn ? '已同意，等待买家寄回' : '退款已完成')
  detailVisible.value = false
  await load()
}

async function doReceive(row: any) {
  const isExchange = isExchangeRefund(row.type)
  const needPay = isExchange && row.diffDirection === 2
  await ElMessageBox.confirm(
    needPay
      ? '确认已收到买家退回的商品？换的是更贵规格，确认后转入「待买家补款」，买家补完差价再补发。'
      : isExchange
        ? '确认已收到买家退回的商品？确认后转入「待商家补发」，库存按明细回补，随后请填写补发物流。'
        : `确认已收到退货并退款 ¥${formatAmount(row.amount)}？确认后立即退款并回补库存，不可撤销。`,
    '确认收货',
    {
      type: 'warning',
      confirmButtonText: isExchange ? '确认收货' : '确认收货并退款',
      cancelButtonText: '再核对一下',
    },
  )
  await api.post(`/admin/refunds/${row.id}/receive`)
  ElMessage.success(
    needPay
      ? '已确认收货，等待买家补款'
      : isExchange
        ? '已确认收货，请填写补发物流'
        : '已确认收货，退款完成',
  )
  detailVisible.value = false
  await load()
}

async function openReship(row: any) {
  reshipTarget.value = row
  reshipCompany.value = RESHIP_COMPANIES[0]
  reshipTrackingNo.value = ''
  reshipVisible.value = true
  // 列表行只有摘要：补拉一次详情，弹层里才列得出要补发的规格
  if (!row.items) {
    try {
      reshipTarget.value = await api.get(`/admin/refunds/${row.id}`)
    } catch {
      // 拉不到就退回原行，至少不影响填物流
    }
  }
}

function openOffline(row: any) {
  offlineTarget.value = row
  offlineNote.value = ''
  offlineVisible.value = true
}

async function doOffline() {
  if (offlineSubmitting.value) return
  const note = offlineNote.value.trim()
  if (!note) {
    ElMessage.warning('请填写收款备注，方便后续对账')
    return
  }
  offlineSubmitting.value = true
  try {
    await api.post(`/admin/refunds/${offlineTarget.value.id}/diff-pay/offline`, { note })
    offlineVisible.value = false
    detailVisible.value = false
    ElMessage.success('已记收款，售后单转「待商家补发」')
    await load()
  } finally {
    offlineSubmitting.value = false
  }
}

async function doReship() {
  if (reshipSubmitting.value) return
  if (reshipTrackingNo.value.trim().length < 4) {
    ElMessage.warning('请填写至少 4 位的运单号')
    return
  }
  reshipSubmitting.value = true
  try {
    await api.post(`/admin/refunds/${reshipTarget.value.id}/reship`, {
      company: reshipCompany.value,
      trackingNo: reshipTrackingNo.value.trim(),
    })
    reshipVisible.value = false
    detailVisible.value = false
    ElMessage.success('补发完成，换货已结束')
    await load()
  } finally {
    reshipSubmitting.value = false
  }
}

async function doReject(row: any) {
  const verifying = canReceiveRefund(row.status)
  const { value } = await ElMessageBox.prompt(
    verifying
      ? '请填写验货不符的理由，买家可在订单详情看到'
      : '请填写拒绝理由，买家可在订单详情看到',
    verifying ? '验货不符，拒绝退款' : '拒绝售后',
    {
      type: 'warning',
      confirmButtonText: '确认拒绝',
      cancelButtonText: '取消',
      inputType: 'textarea',
      inputPlaceholder: verifying
        ? '例如：退回商品有使用痕迹，与寄出时不符'
        : '例如：商品已拆封使用，不符合退款条件',
      inputValidator: (v: string) => {
        const text = (v || '').trim()
        if (!text) return '拒绝理由不能为空'
        if (text.length > 200) return '拒绝理由不超过 200 字'
        return true
      },
    },
  )
  await api.post(`/admin/refunds/${row.id}/reject`, { rejectReason: value.trim() })
  ElMessage.success('已拒绝售后')
  detailVisible.value = false
  await load()
}

/** 区间汇总：与列表解耦，切天数只重拉这一块。 */
async function loadSummary() {
  try {
    summary.value = await api.get('/admin/refunds/summary', { params: { days: summaryDays.value } })
  } catch {
    // 汇总失败不阻塞列表：卡片保持上一次的值
  }
}

/** 原因下拉：字典含停用项也无妨，筛选历史单时仍需要它们。 */
async function loadReasonOptions() {
  try {
    const data: any = await api.get('/admin/refund-reasons')
    reasonOptions.value = buildReasonOptions(data)
  } catch {
    reasonOptions.value = buildReasonOptions([])
  }
}

/** 点条形筛选：再点同一条即取消。 */
function pickReason(code: string) {
  query.reasonCode = query.reasonCode === code ? undefined : code
  query.pageNo = 1
  load()
}

onMounted(load)
</script>

<style scoped>
.reason-panel {
  margin-bottom: 18px;
  padding: 18px 20px 16px;
  background: #fff;
  border: 1px solid var(--yc-border);
  border-radius: 12px;
  box-shadow: var(--yc-shadow);
}
.reason-panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.reason-panel-head h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 650;
  color: #111827;
}
.reason-panel-head p {
  margin: 4px 0 0;
  font-size: 12px;
  color: #9ca3af;
}
.reason-panel-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}
.reason-cards {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin: 14px 0 4px;
}
@media (max-width: 1100px) {
  .reason-cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.reason-card {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 12px 14px;
  background: linear-gradient(180deg, #fafaff 0%, #fff 100%);
  border: 1px solid #eef0f6;
  border-radius: 10px;
}
.reason-card span {
  font-size: 12px;
  color: #9ca3af;
}
.reason-card strong {
  font-size: 20px;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.reason-card small {
  font-size: 11px;
  color: #b0b6c5;
}
.reason-bars {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 10px;
}
.reason-bar {
  display: grid;
  grid-template-columns: 200px 1fr 130px;
  align-items: center;
  gap: 12px;
  padding: 5px 6px;
  background: none;
  border: 1px solid transparent;
  border-radius: 8px;
  cursor: pointer;
  text-align: left;
  transition:
    background 0.16s ease,
    border-color 0.16s ease;
}
.reason-bar:hover {
  background: #f8f7ff;
}
.reason-bar.active {
  background: #f3f0ff;
  border-color: #d9d2fb;
}
.bar-label {
  overflow: hidden;
  font-size: 12px;
  color: #374151;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.muted-label {
  color: #9ca3af;
}
.bar-track {
  height: 8px;
  overflow: hidden;
  background: #f0f1f6;
  border-radius: 999px;
}
.bar-track i {
  display: block;
  height: 100%;
  background: linear-gradient(90deg, #8b5cf6, #6d28d9);
  border-radius: 999px;
}
.bar-track i.unclassified {
  background: linear-gradient(90deg, #d1d5db, #9ca3af);
}
.bar-meta {
  font-size: 11px;
  color: #9ca3af;
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.reason-empty {
  margin: 14px 0 2px;
  font-size: 12px;
  color: #9ca3af;
}
.reason-code {
  margin-left: 8px;
  font-size: 11px;
  color: #b0b6c5;
}
.reason-select {
  width: 160px;
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 18px;
}
@media (max-width: 1200px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.stat-box {
  display: flex;
  align-items: center;
  gap: 13px;
  padding: 15px 18px;
  cursor: pointer;
  background: #fff;
  border: 1px solid var(--yc-border);
  border-radius: 12px;
  box-shadow: var(--yc-shadow);
  transition:
    transform 0.18s ease,
    border-color 0.18s ease;
}
.stat-box:hover {
  transform: translateY(-2px);
  border-color: color-mix(in srgb, var(--c) 40%, white);
}
.stat-box-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  border-radius: 11px;
  background: color-mix(in srgb, var(--c) 12%, white);
  color: var(--c);
  font-size: 18px;
}
.stat-box div:last-child {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stat-box span {
  font-size: 12px;
  color: var(--yc-muted);
}
.stat-box strong {
  font-size: 21px;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.order-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.head-right {
  display: flex;
  align-items: center;
  gap: 12px;
}
.type-select {
  width: 130px;
}
.order-search {
  width: 200px;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
  white-space: nowrap;
}
.table-body {
  padding: 4px 20px 20px;
}
.cell-stack {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.cell-stack small {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  color: #9ca3af;
}
.cell-stack .clamp {
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.no-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.type-tag {
  transform: scale(0.92);
}
.head-buttons {
  display: flex;
  flex-shrink: 0;
  gap: 8px;
}
.close-reason {
  color: #b45309;
}
.close-note {
  margin-left: 8px;
}
.strong {
  font-weight: 650;
  color: #111827;
}
.amount {
  color: #dc2626;
  font-variant-numeric: tabular-nums;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.supplement {
  color: #d97706;
  font-weight: 600;
}
.diff {
  color: #059669;
  font-weight: 600;
}
.status-tabs {
  overflow-x: auto;
}
.batch-bar {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  margin-top: 14px;
  padding: 10px 14px;
  border-radius: 12px;
  border: 1px solid rgba(79, 70, 229, 0.18);
  background: linear-gradient(180deg, rgba(79, 70, 229, 0.06), rgba(79, 70, 229, 0.02));
}
.batch-count {
  font-size: 13px;
  color: #374151;
}
.batch-count b {
  font-size: 15px;
  color: #4f46e5;
  padding: 0 2px;
}
.batch-amount {
  font-size: 13px;
  font-weight: 600;
  color: #0f766e;
}
.batch-hint {
  font-size: 12px;
  color: #9ca3af;
}
.batch-actions {
  display: flex;
  gap: 8px;
  margin-left: auto;
}
.batch-nums {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
.batch-num {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 12px 0;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
}
.batch-num strong {
  font-size: 22px;
  font-weight: 700;
  line-height: 1.1;
}
.batch-num span {
  font-size: 12px;
  color: #9ca3af;
}
.batch-num.success strong {
  color: #10b981;
}
.batch-num.warn strong {
  color: #f59e0b;
}
.batch-num.danger strong {
  color: #f43f5e;
}
.batch-summary {
  margin: 12px 0 10px;
  font-size: 12px;
  color: #6b7280;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 18px;
}
.detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}
.detail-head p {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 4px 0 0;
  font-size: 12px;
  color: #9ca3af;
}
.detail-desc :deep(.el-descriptions__label) {
  width: 110px;
  color: #6b7280;
}
.section-title {
  margin: 20px 0 10px;
  font-size: 13px;
  font-weight: 650;
  color: #374151;
}
.drawer-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 20px;
}
/* 退货轨迹入口：tooltip 需要可包裹的行内元素 */
.trace-entry {
  display: inline-flex;
}
.trace-inline {
  margin-left: 8px;
}
/* 轨迹弹层：与订单页「物流轨迹」保持同一套视觉 */
.trace-loading {
  padding: 20px 0;
  text-align: center;
  font-size: 12px;
  color: var(--yc-muted);
}
.trace-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid #e0e7ff;
  border-radius: 8px;
  background: #f8faff;
}
.trace-head-main,
.trace-head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.trace-company {
  white-space: nowrap;
  font-size: 13px;
  font-weight: 600;
  color: #1e1b4b;
}
.trace-pill {
  flex: none;
  white-space: nowrap;
  padding: 2px 10px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4338ca;
  font-size: 11px;
  font-weight: 600;
}
.trace-pill.signed {
  background: #dcfce7;
  color: #15803d;
}
.trace-pill.delivering {
  background: #dbeafe;
  color: #1d4ed8;
}
.trace-pill.transit {
  background: #e0e7ff;
  color: #4338ca;
}
.trace-pill.picked {
  background: #f1f5f9;
  color: #64748b;
}
.trace-timeline {
  margin-top: 14px;
  max-height: 340px;
  overflow-y: auto;
}
.trace-node {
  position: relative;
  display: flex;
  gap: 10px;
  padding-bottom: 14px;
}
.trace-node::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 12px;
  bottom: 0;
  width: 1px;
  background: #e5e7eb;
}
.trace-node:last-child {
  padding-bottom: 0;
}
.trace-node:last-child::before {
  display: none;
}
.trace-dot {
  flex: none;
  width: 9px;
  height: 9px;
  margin-top: 4px;
  border-radius: 50%;
  background: #d1d5db;
}
.trace-node.latest .trace-dot {
  background: #6d28d9;
  box-shadow: 0 0 0 3px rgba(109, 40, 217, 0.14);
}
.trace-node-desc {
  font-size: 12px;
  color: #6b7280;
  line-height: 1.5;
}
.trace-node.latest .trace-node-desc {
  color: #1e1b4b;
  font-weight: 600;
}
.trace-node-meta {
  display: flex;
  gap: 10px;
  margin-top: 2px;
  font-size: 11px;
  color: #9ca3af;
}
.trace-hint {
  margin-top: 12px;
  font-size: 11px;
  color: #9ca3af;
}
</style>

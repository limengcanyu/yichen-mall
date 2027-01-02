/**
 * 管理端菜单清单（M91）：菜单顺序、图标、进入所需的权限点都只在这里写一份。
 *
 * <p>为什么要单独一份：`router.ts` 与 `Layout.vue` 各自维护一份清单时，「页面能进」和
 * 「菜单看得见」很容易对不上；现在两边都读这里——守卫按 {@link menuOfPath} 查权限点，
 * 侧边栏按 {@link MENUS} 渲染，权限点只在 `perm` 字段写一次。
 *
 * <p>`hidden: true` 的是「有路由、没菜单入口」的页面（库存周转、店铺结算），它们仍然要
 * 参与权限判断，只是不在侧边栏出现。
 */
import type { Component } from 'vue'
import {
  AlarmClock,
  Box,
  Calendar,
  ChatDotRound,
  CircleCheck,
  Clock,
  Coin,
  CreditCard,
  DataAnalysis,
  DataLine,
  Discount,
  Document,
  Download,
  Files,
  Finished,
  FolderOpened,
  Goods,
  List,
  Lock,
  Medal,
  Message,
  Money,
  OfficeBuilding,
  PictureFilled,
  PieChart,
  RefreshLeft,
  Shop,
  Switch,
  TakeawayBox,
  Ticket,
  Tickets,
  Timer,
  TrendCharts,
  User,
  UserFilled,
  Van,
  Wallet,
  ChatLineSquare,
} from '@element-plus/icons-vue'
import type { PermEntry } from './rbac'

export interface MenuEntry extends PermEntry {
  title: string
  icon: Component
  /** 有路由但不上菜单（深链接可达） */
  hidden?: boolean
}

export const MENUS: MenuEntry[] = [
  { path: '/dashboard', title: '工作台', icon: DataAnalysis, perm: 'dashboard:view' },
  { path: '/categories', title: '分类管理', icon: FolderOpened, perm: 'catalog:view' },
  { path: '/products', title: '商品管理', icon: Goods, perm: 'catalog:view' },
  { path: '/suppliers', title: '供应商', icon: OfficeBuilding, perm: 'purchase:view' },
  { path: '/orders', title: '订单管理', icon: List, perm: 'order:view' },
  { path: '/refunds', title: '售后与退款', icon: RefreshLeft, perm: 'refund:view' },
  { path: '/refund-reasons', title: '售后原因', icon: Tickets, perm: 'refund:view' },
  { path: '/refund-analysis', title: '售后归因', icon: PieChart, perm: 'refund:view' },
  { path: '/coupons', title: '优惠券', icon: Ticket, perm: 'mkt:view' },
  { path: '/point-exchanges', title: '积分兑券', icon: Coin, perm: 'mkt:view' },
  { path: '/promotions', title: '满减活动', icon: Discount, perm: 'mkt:view' },
  { path: '/flash-sales', title: '限时折扣', icon: AlarmClock, perm: 'mkt:view' },
  { path: '/discount-review', title: '让利复盘', icon: Money, perm: 'mkt:view' },
  { path: '/freight', title: '运费规则', icon: Van, perm: 'mkt:view' },
  { path: '/banners', title: '首页运营位', icon: PictureFilled, perm: 'mkt:view' },
  { path: '/stock-logs', title: '库存流水', icon: Tickets, perm: 'stock:view' },
  { path: '/stocktakes', title: '库存盘点', icon: Files, perm: 'stocktake:view' },
  { path: '/inventory-turnover', title: '库存周转', icon: TrendCharts, perm: 'stock:view', hidden: true },
  { path: '/replenish', title: '补货建议', icon: Box, perm: 'purchase:view' },
  { path: '/purchase-returns', title: '采购退货', icon: TakeawayBox, perm: 'purchase:view' },
  { path: '/supplier-reconcile', title: '供应商对账', icon: DataLine, perm: 'purchase:view' },
  { path: '/supplier-eval', title: '交付绩效', icon: Timer, perm: 'purchase:view' },
  { path: '/supplier-quality', title: '质量分级', icon: CircleCheck, perm: 'purchase:view' },
  { path: '/payables', title: '应付账期', icon: Calendar, perm: 'finance:view' },
  { path: '/prepayments', title: '预付账款', icon: Message, perm: 'finance:view' },
  { path: '/payment-accounts', title: '资金账户', icon: CreditCard, perm: 'finance:view' },
  { path: '/expenses', title: '费用支出', icon: Coin, perm: 'finance:view' },
  { path: '/cash-transfers', title: '账户转账', icon: Switch, perm: 'finance:view' },
  { path: '/account-closes', title: '期末结账', icon: Finished, perm: 'finance:view' },
  { path: '/bank-statements', title: '银行对账', icon: Money, perm: 'finance:view' },
  { path: '/purchase-invoices', title: '采购发票', icon: Tickets, perm: 'finance:view' },
  { path: '/settlements', title: '店铺结算', icon: Wallet, perm: 'finance:view', hidden: true },
  { path: '/recon', title: '支付对账', icon: Wallet, perm: 'finance:view' },
  { path: '/job-runs', title: '定时任务', icon: Clock, perm: 'system:view' },
  { path: '/oper-logs', title: '操作留痕', icon: Tickets, perm: 'system:view' },
  { path: '/consistency', title: '一致性巡检', icon: CircleCheck, perm: 'system:view' },
  { path: '/notices', title: '消息通知', icon: Message, perm: 'system:view' },
  // 数据导出：报表目标随选择变化（订单 / 库存 / 财务各一套），不做页面级权限点，接口各按自己的点校验
  { path: '/exports', title: '数据导出', icon: Download },
  { path: '/order-invoices', title: '订单开票', icon: Document, perm: 'order:view' },
  { path: '/comments', title: '评价管理', icon: ChatDotRound, perm: 'comment:view' },
  { path: '/consults', title: '商品咨询', icon: ChatLineSquare, perm: 'comment:view' },
  { path: '/members', title: '会员', icon: User, perm: 'member:view' },
  { path: '/member-levels', title: '会员等级', icon: Medal, perm: 'member:view' },
  { path: '/member-rfm', title: '会员分群', icon: UserFilled, perm: 'member:view' },
  { path: '/tenants', title: '店铺管理', icon: Shop, perm: 'tenant:manage', platformOnly: true },
  { path: '/shops', title: '店铺运营', icon: TrendCharts, perm: 'dashboard:view', platformOnly: true },
  // M91：角色与管理员，只有持 rbac:manage 的人能进
  { path: '/roles', title: '角色权限', icon: Lock, perm: 'rbac:manage' },
  { path: '/users', title: '管理员', icon: User, perm: 'rbac:manage' },
]

/** 按路由路径查菜单项（权限点与平台专属标记都从这里取）。 */
export function menuOfPath(path: string): MenuEntry | undefined {
  return MENUS.find(entry => entry.path === path)
}

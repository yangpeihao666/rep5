package com.sky.portal.portal;

import com.sky.portal.config.PortalProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 各系统入口目录与角色可见性规则（门户侧权威规则，前端只渲染 BFF 返回的卡片）。
 *
 * 可见性口径（与三系统实际准入对齐，整合收尾核对版；executive-readonly 只读看全部）：
 * - 订货 ordering：除 warehouse 外全部角色（logistics=物流配送；finance-accountant/
 *   finance-reviewer/cashier/executive-readonly 落 FINANCE_READONLY 只读；warehouse 明确拒绝）
 * - ERP erp      ：除 cashier 外全部角色（store-manager/procurement-specialist/area-manager
 *   为 MERCHANT 本店只读，须 storeCode；finance 系列/executive 为 FINANCE 只读；cashier 拒绝）
 * - MES mes      ：中央厨房生产岗 production-manager/operator/quality +
 *   集团管理员 + 高管只读；其余角色无卡片（生产现场系统，不对门店/财务岗开放）
 * - HR hr        ：人事管理员 hr-admin（全集团人事考勤排班）+ 普通员工 employee
 *   （本人考勤/排班/请假）+ 店长 store-manager 复用（本店排班审批，须 storeCode）
 *   + 集团管理员 + 高管只读；其余角色无卡片（人事数据敏感，不对采购/仓库/财务岗开放）
 * - TMS tms      ：调度 dispatcher（排线/派车/异常处置）+ 司机 driver（本人配送任务）
 *   + 集团管理员 + 高管只读；其余角色无卡片（配送现场系统，门店收货提醒走订货
 *   待办、配送费走财务凭证，不对门店/采购/财务岗开放 TMS 本体）
 * - WMS wms      ：仓储管理员 warehouse-admin（库位/波次/盘点审核）+ 作业员
 *   operator（上架/拣货/盘点执行，复用既有现场作业角色，与 WMS 本地
 *   OPERATOR 同名直映）+ 集团管理员 + 高管只读；其余角色无卡片
 *   （仓内作业系统）。既有 warehouse 是 ERP 仓库账角色，不自动扩权进
 *   WMS（仿 TMS 的 logistics 不自动进 TMS 先例）；仓储管理权限须另行
 *   授予 warehouse-admin。
 * - 财务 finance ：集团管理员、财务会计、财务复核、收银、高管只读、店长（本店损益只读）；
 *   hq-purchasing/area-manager/procurement-specialist/warehouse/logistics 明确拒绝
 * 前提：订货须有同名本地员工档案且集团角色交集非空（见门户 README 启动验证步骤），
 * 卡片可见不等于绕过各系统本地建档/数据范围校验。
 * 无任何匹配角色 → 无卡片（前端提示联系管理员开通），不默认放行。
 */
@Component
public class SystemCatalog {

    public static class SystemDef {
        public final String system;       // ordering / erp / mes / hr / tms / wms / finance
        public final String displayName;  // 中文名
        public final String description;
        public final String baseUrl;      // BFF 服务端调待办 API 用
        public final String entryUrl;     // 浏览器跳转入口
        public final Set<String> visibleRoles;

        SystemDef(String system, String displayName, String description,
                  String baseUrl, String entryUrl, Set<String> visibleRoles) {
            this.system = system;
            this.displayName = displayName;
            this.description = description;
            this.baseUrl = baseUrl;
            this.entryUrl = entryUrl;
            this.visibleRoles = visibleRoles;
        }

        public boolean visibleTo(List<String> roles) {
            if (roles == null) return false;
            for (String r : roles) {
                if (visibleRoles.contains(r)) return true;
            }
            return false;
        }

        public Map<String, Object> toCard() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("system", system);
            m.put("displayName", displayName);
            m.put("description", description);
            m.put("entryUrl", entryUrl);
            return m;
        }
    }

    private final List<SystemDef> all = new ArrayList<>();

    public SystemCatalog(PortalProperties props) {
        PortalProperties.Systems s = props.getSystems();
        all.add(new SystemDef("ordering", "集团订货系统",
                "门店订货、总部审批、供应商直送与中央仓配送",
                s.getOrderingBaseUrl(), s.getOrderingEntryUrl(),
                Set.of("group-admin", "hq-purchasing", "area-manager",
                        "store-manager", "procurement-specialist", "logistics",
                        "finance-accountant", "finance-reviewer", "cashier",
                        "executive-readonly")));
        all.add(new SystemDef("erp", "供应链 ERP",
                "供应商、物料、仓库批次库存、采购与成本",
                s.getErpBaseUrl(), s.getErpEntryUrl(),
                Set.of("group-admin", "hq-purchasing", "area-manager", "store-manager",
                        "procurement-specialist", "warehouse", "logistics",
                        "finance-accountant", "finance-reviewer", "executive-readonly")));
        all.add(new SystemDef("mes", "中央厨房 MES",
                "生产工单、工序报工、质检与半成品批次",
                s.getMesBaseUrl(), s.getMesEntryUrl(),
                Set.of("production-manager", "operator", "quality",
                        "group-admin", "executive-readonly")));
        all.add(new SystemDef("hr", "人事考勤系统",
                "员工档案、考勤排班、请假审批与月结人件费",
                s.getHrBaseUrl(), s.getHrEntryUrl(),
                Set.of("hr-admin", "employee", "store-manager",
                        "group-admin", "executive-readonly")));
        all.add(new SystemDef("tms", "物流配送 TMS",
                "配送任务、排线派车、签收与异常、配送费结算",
                s.getTmsBaseUrl(), s.getTmsEntryUrl(),
                Set.of("dispatcher", "driver",
                        "group-admin", "executive-readonly")));
        all.add(new SystemDef("wms", "仓储作业 WMS",
                "库位管理、收货上架、波次拣货、盘点与效期预警",
                s.getWmsBaseUrl(), s.getWmsEntryUrl(),
                Set.of("warehouse-admin", "operator",
                        "group-admin", "executive-readonly")));
        all.add(new SystemDef("finance", "财务系统",
                "总账凭证、应付三单匹配、门店损益与预算",
                s.getFinanceBaseUrl(), s.getFinanceEntryUrl(),
                Set.of("group-admin", "finance-accountant", "finance-reviewer",
                        "cashier", "executive-readonly", "store-manager")));
    }

    /** 当前用户可见的系统（保持订货→ERP→MES→HR→TMS→WMS→财务顺序）。 */
    public List<SystemDef> visibleSystems(List<String> roles) {
        List<SystemDef> out = new ArrayList<>();
        for (SystemDef d : all) {
            if (d.visibleTo(roles)) out.add(d);
        }
        return out;
    }

    public List<SystemDef> all() {
        return all;
    }

    /** 全部 realm roles（与 Keycloak realm 导入 JSON 一致，供演示模式与文档校验）。 */
    public static final List<String> ALL_ROLES = Arrays.asList(
            "group-admin", "hq-purchasing", "area-manager", "store-manager",
            "procurement-specialist", "warehouse", "logistics",
            "production-manager", "operator", "quality",
            "finance-accountant", "finance-reviewer", "cashier",
            "hr-admin", "employee", "dispatcher", "driver",
            "warehouse-admin", "executive-readonly");
}

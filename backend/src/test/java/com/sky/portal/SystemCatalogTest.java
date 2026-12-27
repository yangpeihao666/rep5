package com.sky.portal;

import com.sky.portal.config.PortalProperties;
import com.sky.portal.portal.SystemCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 角色 → 系统入口卡片显隐单测。 */
class SystemCatalogTest {

    private SystemCatalog catalog() {
        PortalProperties props = new PortalProperties();
        props.getSystems().setOrderingBaseUrl("http://localhost:8080");
        props.getSystems().setErpBaseUrl("http://localhost:8081");
        props.getSystems().setMesBaseUrl("http://localhost:8084");
        props.getSystems().setHrBaseUrl("http://localhost:8085");
        props.getSystems().setTmsBaseUrl("http://localhost:8086");
        props.getSystems().setWmsBaseUrl("http://localhost:8087");
        props.getSystems().setFinanceBaseUrl("http://localhost:8082");
        props.getSystems().setOrderingEntryUrl("http://localhost:8080/");
        props.getSystems().setErpEntryUrl("http://localhost:8081/");
        props.getSystems().setMesEntryUrl("http://localhost:5176/");
        props.getSystems().setHrEntryUrl("http://localhost:8085/");
        props.getSystems().setTmsEntryUrl("http://localhost:5178/");
        props.getSystems().setWmsEntryUrl("http://localhost:5179/");
        props.getSystems().setFinanceEntryUrl("http://localhost:8082/");
        return new SystemCatalog(props);
    }

    private List<String> visible(String... roles) {
        return catalog().visibleSystems(List.of(roles)).stream()
                .map(d -> d.system).collect(Collectors.toList());
    }

    @Test
    void groupAdminAndExecutiveSeeAll() {
        assertEquals(List.of("ordering", "erp", "mes", "hr", "tms", "wms", "finance"), visible("group-admin"));
        assertEquals(List.of("ordering", "erp", "mes", "hr", "tms", "wms", "finance"), visible("executive-readonly"));
    }

    @Test
    void productionRolesSeeMesOnly() {
        // 中央厨房生产岗只进 MES，不给订货/ERP/财务卡片
        assertEquals(List.of("mes"), visible("production-manager"));
        assertEquals(List.of("mes", "wms"), visible("operator"));
        assertEquals(List.of("mes"), visible("quality"));
        // MES 卡片地址：后端 8084 待办、前端入口 5176
        SystemCatalog.SystemDef mes = catalog().all().stream()
                .filter(d -> "mes".equals(d.system)).findFirst().orElseThrow();
        assertEquals("中央厨房 MES", mes.displayName);
        assertEquals("http://localhost:8084", mes.baseUrl);
        assertEquals("http://localhost:5176/", mes.entryUrl);
    }

    @Test
    void hrRolesSeeHrOnlyAndStoreManagerReused() {
        // 人事管理员/普通员工只进 HR；HR 卡片地址：后端 8085 待办、入口 8085
        assertEquals(List.of("hr"), visible("hr-admin"));
        assertEquals(List.of("hr"), visible("employee"));
        SystemCatalog.SystemDef hr = catalog().all().stream()
                .filter(d -> "hr".equals(d.system)).findFirst().orElseThrow();
        assertEquals("人事考勤系统", hr.displayName);
        assertEquals("http://localhost:8085", hr.baseUrl);
        assertEquals("http://localhost:8085/", hr.entryUrl);
    }

    @Test
    void tmsRolesSeeTmsOnly() {
        // 调度/司机只进 TMS；TMS 卡片地址：后端 8086 待办、前端入口 5178
        assertEquals(List.of("tms"), visible("dispatcher"));
        assertEquals(List.of("tms"), visible("driver"));
        SystemCatalog.SystemDef tms = catalog().all().stream()
                .filter(d -> "tms".equals(d.system)).findFirst().orElseThrow();
        assertEquals("物流配送 TMS", tms.displayName);
        assertEquals("http://localhost:8086", tms.baseUrl);
        assertEquals("http://localhost:5178/", tms.entryUrl);
        // 既有 logistics（订货物流配送/ERP 拣货）不自动获得 TMS 卡片，TMS 准入只认 dispatcher/driver
        assertEquals(List.of("ordering", "erp"), visible("logistics"));
    }

    @Test
    void wmsRolesSeeWmsAndLegacyWarehouseNotAutoGranted() {
        // 仓储管理员只进 WMS，作业员 operator 复用（MES+WMS）；WMS 卡片：后端 8087、前端 5179
        assertEquals(List.of("wms"), visible("warehouse-admin"));
        assertEquals(List.of("mes", "wms"), visible("operator"));
        SystemCatalog.SystemDef wms = catalog().all().stream()
                .filter(d -> "wms".equals(d.system)).findFirst().orElseThrow();
        assertEquals("仓储作业 WMS", wms.displayName);
        assertEquals("http://localhost:8087", wms.baseUrl);
        assertEquals("http://localhost:5179/", wms.entryUrl);
        // 既有 warehouse（ERP 仓库账）不自动扩权进 WMS
        assertEquals(List.of("erp"), visible("warehouse"));
    }

    @Test
    void storeManagerSeesAllThree() {
        // 订货店长 + ERP 本店只读（MERCHANT）+ HR 本店排班审批（store-manager 复用）+ 财务本店损益只读
        assertEquals(List.of("ordering", "erp", "hr", "finance"), visible("store-manager"));
    }

    @Test
    void warehouseSeesErpOnlyLogisticsSeesOrderingAndErp() {
        // warehouse 在订货/财务均被拒绝；logistics 订货=物流配送、ERP=拣货，财务拒绝
        assertEquals(List.of("erp"), visible("warehouse"));
        assertEquals(List.of("ordering", "erp"), visible("logistics"));
    }

    @Test
    void financeRolesSeeOrderingReadonlyAndFinance() {
        // 财务三角色在订货落 FINANCE_READONLY 只读；ERP：会计/复核只读，cashier 拒绝
        assertEquals(List.of("ordering", "erp", "finance"), visible("finance-accountant"));
        assertEquals(List.of("ordering", "erp", "finance"), visible("finance-reviewer"));
        assertEquals(List.of("ordering", "finance"), visible("cashier"));
    }

    @Test
    void purchasingRolesSeeOrderingAndErp() {
        assertEquals(List.of("ordering", "erp"), visible("hq-purchasing"));
        assertEquals(List.of("ordering", "erp"), visible("procurement-specialist"));
        assertEquals(List.of("ordering", "erp"), visible("area-manager"));
    }

    @Test
    void unknownOrEmptyRolesSeeNothing() {
        assertTrue(visible().isEmpty(), "无角色不默认放行");
        assertTrue(visible("some-unknown-role").isEmpty());
        assertTrue(catalog().visibleSystems(null).isEmpty());
    }

    @Test
    void multipleRolesUnion() {
        assertEquals(List.of("ordering", "erp", "hr", "finance"),
                visible("warehouse", "cashier", "store-manager"));
        assertEquals(List.of("erp", "mes", "wms"), visible("warehouse", "operator"));
    }
}

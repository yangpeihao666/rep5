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
        props.getSystems().setFinanceBaseUrl("http://localhost:8082");
        props.getSystems().setOrderingEntryUrl("http://localhost:8080/");
        props.getSystems().setErpEntryUrl("http://localhost:8081/");
        props.getSystems().setFinanceEntryUrl("http://localhost:8082/");
        return new SystemCatalog(props);
    }

    private List<String> visible(String... roles) {
        return catalog().visibleSystems(List.of(roles)).stream()
                .map(d -> d.system).collect(Collectors.toList());
    }

    @Test
    void groupAdminAndExecutiveSeeAll() {
        assertEquals(List.of("ordering", "erp", "finance"), visible("group-admin"));
        assertEquals(List.of("ordering", "erp", "finance"), visible("executive-readonly"));
    }

    @Test
    void storeManagerSeesAllThree() {
        // 订货店长 + ERP 本店只读（MERCHANT）+ 财务本店损益只读
        assertEquals(List.of("ordering", "erp", "finance"), visible("store-manager"));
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
        assertEquals(List.of("ordering", "erp", "finance"),
                visible("warehouse", "cashier", "store-manager"));
    }
}

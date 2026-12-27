import { describe, expect, it } from 'vitest'
import { visibleSystemsForRoles } from '../api/portal'

// 前端角色显隐镜像与 BFF SystemCatalog 同口径（权威在 BFF，此处防口径漂移）
describe('visibleSystemsForRoles', () => {
  it('集团管理员与高管只读看全部', () => {
    expect(visibleSystemsForRoles(['group-admin'])).toEqual(['ordering', 'erp', 'mes', 'hr', 'tms', 'wms', 'finance'])
    expect(visibleSystemsForRoles(['executive-readonly'])).toEqual([
      'ordering',
      'erp',
      'mes',
      'hr',
      'tms',
      'wms',
      'finance',
    ])
  })

  it('店长看订货+HR+财务，仓库/物流只看 ERP，财务岗只看财务', () => {
    expect(visibleSystemsForRoles(['store-manager'])).toEqual(['ordering', 'hr', 'finance'])
    expect(visibleSystemsForRoles(['warehouse'])).toEqual(['erp'])
    expect(visibleSystemsForRoles(['logistics'])).toEqual(['erp'])
    expect(visibleSystemsForRoles(['finance-accountant'])).toEqual(['finance'])
    expect(visibleSystemsForRoles(['cashier'])).toEqual(['finance'])
  })

  it('中央厨房生产岗只看 MES', () => {
    expect(visibleSystemsForRoles(['production-manager'])).toEqual(['mes'])
    expect(visibleSystemsForRoles(['operator'])).toEqual(['mes', 'wms'])
    expect(visibleSystemsForRoles(['quality'])).toEqual(['mes'])
  })

  it('人事岗/普通员工只看 HR', () => {
    expect(visibleSystemsForRoles(['hr-admin'])).toEqual(['hr'])
    expect(visibleSystemsForRoles(['employee'])).toEqual(['hr'])
  })

  it('调度/司机只看 TMS', () => {
    expect(visibleSystemsForRoles(['dispatcher'])).toEqual(['tms'])
    expect(visibleSystemsForRoles(['driver'])).toEqual(['tms'])
  })

  it('仓储管理员只看 WMS，operator 复用 MES+WMS，旧 warehouse 不自动扩权', () => {
    expect(visibleSystemsForRoles(['warehouse-admin'])).toEqual(['wms'])
    expect(visibleSystemsForRoles(['operator'])).toEqual(['mes', 'wms'])
    expect(visibleSystemsForRoles(['warehouse'])).toEqual(['erp'])
  })

  it('采购类看订货+ERP', () => {
    expect(visibleSystemsForRoles(['hq-purchasing'])).toEqual(['ordering', 'erp'])
    expect(visibleSystemsForRoles(['procurement-specialist'])).toEqual(['ordering', 'erp'])
    expect(visibleSystemsForRoles(['area-manager'])).toEqual(['ordering', 'erp'])
  })

  it('无角色/未知角色不放行，多角色取并集', () => {
    expect(visibleSystemsForRoles([])).toEqual([])
    expect(visibleSystemsForRoles(['unknown'])).toEqual([])
    expect(visibleSystemsForRoles(['warehouse', 'cashier', 'store-manager'])).toEqual([
      'ordering',
      'erp',
      'hr',
      'finance',
    ])
  })
})

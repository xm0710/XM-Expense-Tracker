package com.xm.expense

import com.xm.expense.data.BillImporter
import com.xm.expense.domain.BillType
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Pool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.9 分类映射专项测试（纯 JVM）。
 *
 * 每条用例对应需求文档验收里的一行数字：咖啡 66.02、奶茶 29.00、水 4.00、
 * 遇见小面储值 80 归三餐——这些钱一旦映射错，池子就全歪了。
 */
class CategoryV9Test {

    private fun map(cat: String, sub: String = "", note: String = "") =
        BillImporter.CategoryMapper.map(BillType.EXPENSE, cat, sub, note)

    // ---------------- 饮品四分 ----------------

    @Test
    fun `咖啡类饮品归咖啡弹性`() {
        // 库迪金奖美式：真实样本里 12 笔、66.02 元
        val (id, need, _) = map("餐饮美食", "库迪咖啡", "爆款金奖美式4选1")
        assertEquals("c_coffee", id)
        assertEquals(NeedType.FLEX, need)
        val (luckin, _, _) = map("", "", "luckin coffee 拿铁")
        assertEquals("c_coffee", luckin)
    }

    @Test
    fun `奶茶甜品归奶茶弹性`() {
        val (id, need, _) = map("商户消费", "糖水铺", "冰糖水")
        assertEquals("c_milktea", id)
        assertEquals(NeedType.FLEX, need)
    }

    @Test
    fun `瓶装饮料归饮料弹性`() {
        val (id, need, _) = map("商户消费", "便利店", "可口可乐 330ml")
        assertEquals("c_drink", id)
        assertEquals(NeedType.FLEX, need)
    }

    @Test
    fun `直饮水归水刚需，家里水费归日用`() {
        // 直饮水充值：真实样本 2 笔 4.00
        val (id, need, _) = map("商户消费", "直饮水服务", "充值")
        assertEquals("c_water", id)
        assertEquals(NeedType.NEED, need)
        // 桶装水也是水
        val (w2, _, _) = map("", "", "桶装水订购")
        assertEquals("c_water", w2)
        // 家里交的水费是日用——喝的水和用的水不是一个东西
        val (daily, _, _) = map("充值缴费", "水费", "")
        assertEquals("c_daily", daily)
    }

    // ---------------- 储值规则 ----------------

    @Test
    fun `会员储值归三餐而不是娱乐`() {
        // 遇见小面 会员储值 80：储值规则必须压过「会员」规则
        val (id, need, _) = map("餐饮美食", "遇见小面", "会员储值")
        assertEquals("c_meal", id)
        assertEquals(NeedType.NEED, need)
    }

    @Test
    fun `纯会员充值仍归娱乐`() {
        val (id, _, _) = map("会员充值", "视频会员", "")
        assertEquals("c_fun", id)
    }

    // ---------------- 置信度与兜底 ----------------

    @Test
    fun `关键词命中是高置信`() {
        val (_, _, conf) = map("餐饮美食", "麦当劳", "巨无霸")
        assertEquals(BillImporter.Confidence.HIGH, conf)
    }

    @Test
    fun `电信充值缴费归日用刚需`() {
        // 电信充值 25.95：样本里被兜底进网购·弹性的典型
        val (id, need, _) = map("充值缴费", "电信", "充值中心")
        assertEquals("c_daily", id)
        assertEquals(NeedType.NEED, need)
        // 话费也是日用（文档第十节），不再单独占「话费」分类
        val (p2, _, _) = map("", "", "话费充值")
        assertEquals("c_daily", p2)
    }

    @Test
    fun `水电燃气话费电信充值落固定必扣池`() {
        // v0.9.1 拍板：电费/水费/燃气/话费/电信充值是每月固定要扣的钱，
        // 落固定必扣池，不占基础生存池的日均（分类仍是日用·刚需）。
        listOf(
            map("充值缴费", "电信", "充值中心"),
            map("", "", "话费充值"),
            map("充值缴费", "水费", ""),
            map("生活缴费", "电费", ""),
            map("", "", "燃气费"),
            map("生活缴费", "水电费", "")
        ).forEach { m ->
            assertEquals("c_daily", m.categoryId)
            assertEquals(Pool.FIXED, m.pool)
        }
        // 房租物业没被点名，维持原样：pool = null → 入库时按 NEED 推导进基础池
        val rent = map("住房", "房租", "")
        assertEquals("c_daily", rent.categoryId)
        assertEquals(null, rent.pool)
        // 喝的水（直饮水/桶装水）仍归 c_water 基础池，别被水费规则抢走
        val drink = map("商户消费", "直饮水服务", "充值")
        assertEquals("c_water", drink.categoryId)
        assertEquals(null, drink.pool)
    }

    @Test
    fun `关键词命中必然是高置信`() {
        // 分类独有关键词同样在整体匹配里先命中——置信度只分「命中 / 兜底」两档
        val (_, _, conf) = map("交通出行", "长途客运", "")
        assertEquals(BillImporter.Confidence.HIGH, conf)
    }

    @Test
    fun `兜底落其他弹性且是低置信`() {
        // 文档 10.1-5：禁止默认塞进网购，兜底必须落「其他」并进待核对
        val (id, need, conf) = map("不知道什么分类", "神秘商户", "奇怪的东西")
        assertEquals("c_other", id)
        assertEquals(NeedType.FLEX, need)
        assertEquals(BillImporter.Confidence.LOW, conf)
    }

    @Test
    fun `收入兜底落其他收入`() {
        val (id, _, conf) = BillImporter.CategoryMapper.map(
            BillType.INCOME, "来路不明的钱", "", ""
        )
        assertEquals("i_other", id)
        assertEquals(BillImporter.Confidence.LOW, conf)
    }

    // ---------------- 三餐关键词不回退 ----------------

    @Test
    fun `广府菜排骨不再掉进网购`() {
        val (id, need, _) = map("餐饮美食", "广府菜馆", "干蒸排骨")
        assertEquals("c_meal", id)
        assertEquals(NeedType.NEED, need)
    }

    @Test
    fun `日用充值缴费归刚需`() {
        // 电信充值 25.95：样本里被兜底进网购·弹性的典型
        val (id, need, _) = map("充值缴费", "电信", "充值中心")
        assertTrue(id == "c_daily" || id == "c_phone")
        assertEquals(NeedType.NEED, need)
    }
}

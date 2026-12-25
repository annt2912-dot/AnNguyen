package com.annguyen.staff

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bo Dinh tuyen Giao dien & Phan quyen 9 Vai tro / Phong ban tren Android APK (v8.8.0).
 * Khop truc tiep voi RBAC88_DEPT_CATALOG_ trong RBAC_8B_DeptWorkspaceMatrix_v88.gs.
 */
object DeptHomeRouter {

    const val MOD_QR_APPROVER = "APK_QR_APPROVER"
    const val MOD_EXEC_OVERVIEW = "APK_EXEC_OVERVIEW"
    const val MOD_LICENSE_PIN = "APK_LICENSE_PIN"
    const val MOD_SALES_CRM = "APK_SALES_CRM_QUOTE"
    const val MOD_FIELD_BBNT = "APK_FIELD_BBNT_SERIAL"
    const val MOD_WMS_STOCK = "APK_WMS_SCAN_STOCK"
    const val MOD_ACC_PAYREQ = "APK_ACC_BANK_PAYREQ"
    const val MOD_HR_DEVICES = "APK_HR_DEVICE_ADMIN"
    const val MOD_MY_SECURITY = "APK_MY_SECURITY"

    data class DeptMobileProfile(
        val deptRole: String,
        val badgeText: String,
        val labelVn: String,
        val shortDescVn: String,
        val themeTone: String,
        val defaultTab: String,
        val allowedModules: List<String>,
        val isReadOnlyMode: Boolean,
        val canPostWmsInOut: Boolean,
        val canApprovePayReq: Boolean,
        val canCreatePayReq: Boolean,
        val canIssueLicensePin: Boolean,
        val canManageTrustedDevices: Boolean,
        val canManageHrProfiles: Boolean
    ) {
        fun accentColor(): Int = when (themeTone.uppercase()) {
            "GREEN" -> UiKitMobileV88.COLOR_GREEN
            "PURPLE" -> UiKitMobileV88.COLOR_PURPLE
            "TEAL" -> UiKitMobileV88.COLOR_TEAL
            "AMBER" -> UiKitMobileV88.COLOR_AMBER
            "MUTED" -> UiKitMobileV88.COLOR_MUTED
            else -> UiKitMobileV88.COLOR_NAVY
        }

        fun softBgColor(): Int = when (themeTone.uppercase()) {
            "GREEN" -> UiKitMobileV88.COLOR_GREEN_SOFT
            "PURPLE" -> UiKitMobileV88.COLOR_PURPLE_SOFT
            "TEAL" -> UiKitMobileV88.COLOR_TEAL_SOFT
            "AMBER" -> UiKitMobileV88.COLOR_AMBER_SOFT
            else -> Color.parseColor("#EFF6FF")
        }
    }

    fun getTabShortTitle(moduleCode: String): String = when (moduleCode) {
        MOD_QR_APPROVER -> "📱 Mở Khóa QR"
        MOD_EXEC_OVERVIEW -> "📊 Điều Hành"
        MOD_FIELD_BBNT -> "🔧 BBNT & Serial"
        MOD_WMS_STOCK -> "📦 Kho WMS"
        MOD_SALES_CRM -> "💼 Kinh Doanh"
        MOD_ACC_PAYREQ -> "🧾 Duyệt Chi"
        MOD_LICENSE_PIN -> "🔑 Cấp Key PIN"
        MOD_HR_DEVICES -> "🛡 Phòng Ban & TB"
        MOD_MY_SECURITY -> "🔐 Bảo Mật Của Tôi"
        else -> moduleCode
    }

    fun resolveProfile(session: TrustedDeviceManager.ActiveStaffSession): DeptMobileProfile {
        val rawJson = try {
            JSONObject(session.workspaceProfileJson)
        } catch (_: Exception) {
            JSONObject()
        }
        val role = normalizeDeptRole(
            rawJson.optString("deptRole", session.deptRoleV88),
            session.coreRole
        )
        val fallback = buildFallbackProfile(role)
        val caps = rawJson.optJSONObject("capabilities")

        val srvMods = jsonArrayToList(rawJson.optJSONArray("apkAllowedModules"))
        val mergedMods = LinkedHashSet<String>()
        mergedMods.add(MOD_QR_APPROVER)
        if (srvMods.isNotEmpty()) {
            mergedMods.addAll(srvMods)
        } else {
            mergedMods.addAll(fallback.allowedModules)
        }
        mergedMods.add(MOD_MY_SECURITY)

        val defTab = rawJson.optString("apkDefaultTab", fallback.defaultTab)
            .takeIf { it.isNotBlank() && mergedMods.contains(it) }
            ?: fallback.defaultTab

        val isRo = caps?.optBoolean("isReadOnlyMode", fallback.isReadOnlyMode) ?: fallback.isReadOnlyMode

        return DeptMobileProfile(
            deptRole = role,
            badgeText = rawJson.optString("badgeText", fallback.badgeText).ifBlank { fallback.badgeText },
            labelVn = rawJson.optString("labelVn", session.departmentLabel).ifBlank { fallback.labelVn },
            shortDescVn = rawJson.optString("shortDescVn", fallback.shortDescVn).ifBlank { fallback.shortDescVn },
            themeTone = rawJson.optString("themeTone", fallback.themeTone).ifBlank { fallback.themeTone },
            defaultTab = defTab,
            allowedModules = mergedMods.toList(),
            isReadOnlyMode = isRo,
            canPostWmsInOut = !isRo && (caps?.optBoolean("canPostWmsInOutTransfer", fallback.canPostWmsInOut) ?: fallback.canPostWmsInOut),
            canApprovePayReq = !isRo && (caps?.optBoolean("canApprovePaymentRequest", fallback.canApprovePayReq) ?: fallback.canApprovePayReq),
            canCreatePayReq = !isRo && (caps?.optBoolean("canCreatePaymentRequest", fallback.canCreatePayReq) ?: fallback.canCreatePayReq),
            canIssueLicensePin = !isRo && (caps?.optBoolean("canIssueLicenseKey", fallback.canIssueLicensePin) ?: fallback.canIssueLicensePin),
            canManageTrustedDevices = !isRo && (caps?.optBoolean("canManageTrustedDevices", fallback.canManageTrustedDevices) ?: fallback.canManageTrustedDevices),
            canManageHrProfiles = !isRo && (caps?.optBoolean("canManageHrProfiles", fallback.canManageHrProfiles) ?: fallback.canManageHrProfiles)
        )
    }

    fun normalizeDeptRole(raw: String?, coreFallback: String?): String {
        val u = (raw ?: "").trim().uppercase()
        return when {
            u == "ROOT_ADMIN" -> "ROOT_ADMIN"
            u == "ADMIN" || u.contains("GIAM_DOC") || u == "MANAGER_ADMIN" -> "ADMIN"
            u == "ACCOUNTANT" || u.contains("KE_TOAN") || u == "FINANCE" -> "ACCOUNTANT"
            u == "SALES" || u == "SALE" || u.contains("KINH_DOANH") || u.contains("THAU") -> "SALES"
            u == "ENGINEER" || u == "TECHNICIAN" || u.contains("KY_SU") || u.contains("KY_THUAT") -> "ENGINEER"
            u == "WAREHOUSE" || u == "WMS" || u.contains("KHO") -> "WAREHOUSE"
            u == "HR_ADMIN" || u == "HR" || u.contains("NHAN_SU") -> "HR_ADMIN"
            u == "CSKH" -> "CSKH"
            u == "VIEWER" || u == "READONLY" -> "VIEWER"
            else -> when ((coreFallback ?: "").trim().uppercase()) {
                "ROOT_ADMIN" -> "ROOT_ADMIN"
                "ADMIN" -> "ADMIN"
                "ACCOUNTANT" -> "ACCOUNTANT"
                "TECHNICIAN" -> "ENGINEER"
                "VIEWER" -> "VIEWER"
                else -> "CSKH"
            }
        }
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    private fun buildFallbackProfile(role: String): DeptMobileProfile = when (role) {
        "ROOT_ADMIN", "ADMIN" -> DeptMobileProfile(
            deptRole = role,
            badgeText = if (role == "ROOT_ADMIN") "👑 ADMIN GỐC" else "🛡 BAN GIÁM ĐỐC",
            labelVn = "Ban Giám đốc / Quản trị Điều hành",
            shortDescVn = "Toàn quyền Duyệt QR, Điều hành 2 Pháp nhân, Cấp Key ANM4 bằng PIN, Duyệt Chi & Quản trị Thiết bị",
            themeTone = if (role == "ROOT_ADMIN") "GREEN" else "NAVY",
            defaultTab = MOD_EXEC_OVERVIEW,
            allowedModules = listOf(MOD_QR_APPROVER, MOD_EXEC_OVERVIEW, MOD_LICENSE_PIN, MOD_ACC_PAYREQ, MOD_WMS_STOCK, MOD_SALES_CRM, MOD_FIELD_BBNT, MOD_HR_DEVICES),
            isReadOnlyMode = false,
            canPostWmsInOut = true,
            canApprovePayReq = true,
            canCreatePayReq = true,
            canIssueLicensePin = true,
            canManageTrustedDevices = true,
            canManageHrProfiles = true
        )
        "ACCOUNTANT" -> DeptMobileProfile(
            deptRole = "ACCOUNTANT",
            badgeText = "🧾 PHÒNG KẾ TOÁN",
            labelVn = "Phòng Kế toán — Thuế & Ngân hàng",
            shortDescVn = "Duyệt Đề nghị Chi MISA AMIS, Theo dõi Dòng tiền 2 Pháp nhân & Tra cứu Tồn kho WMS",
            themeTone = "PURPLE",
            defaultTab = MOD_ACC_PAYREQ,
            allowedModules = listOf(MOD_QR_APPROVER, MOD_ACC_PAYREQ, MOD_EXEC_OVERVIEW, MOD_WMS_STOCK),
            isReadOnlyMode = false,
            canPostWmsInOut = false,
            canApprovePayReq = true,
            canCreatePayReq = true,
            canIssueLicensePin = false,
            canManageTrustedDevices = false,
            canManageHrProfiles = false
        )
        "SALES" -> DeptMobileProfile(
            deptRole = "SALES",
            badgeText = "💼 KINH DOANH & THẦU",
            labelVn = "Phòng Kinh doanh — Dự án & Đấu thầu",
            shortDescVn = "Tra cứu MST Bệnh viện/Phòng khám, Kiểm tra Tồn kho sẵn bán WMS, Lập Đề nghị Chi & Hộp việc",
            themeTone = "TEAL",
            defaultTab = MOD_SALES_CRM,
            allowedModules = listOf(MOD_QR_APPROVER, MOD_SALES_CRM, MOD_WMS_STOCK, MOD_EXEC_OVERVIEW),
            isReadOnlyMode = false,
            canPostWmsInOut = false,
            canApprovePayReq = false,
            canCreatePayReq = true,
            canIssueLicensePin = false,
            canManageTrustedDevices = false,
            canManageHrProfiles = false
        )
        "ENGINEER" -> DeptMobileProfile(
            deptRole = "ENGINEER",
            badgeText = "🔧 KỸ SƯ & BẢO HÀNH",
            labelVn = "Phòng Kỹ sư — Lắp đặt & Bảo hành TBYT",
            shortDescVn = "Chụp Biên bản BBNT / Tem Serial lên Drive, Tra cứu Bảo hành & Xuất/Nhập Linh kiện WMS",
            themeTone = "AMBER",
            defaultTab = MOD_FIELD_BBNT,
            allowedModules = listOf(MOD_QR_APPROVER, MOD_FIELD_BBNT, MOD_WMS_STOCK),
            isReadOnlyMode = false,
            canPostWmsInOut = true,
            canApprovePayReq = false,
            canCreatePayReq = true,
            canIssueLicensePin = false,
            canManageTrustedDevices = false,
            canManageHrProfiles = false
        )
        "WAREHOUSE" -> DeptMobileProfile(
            deptRole = "WAREHOUSE",
            badgeText = "📦 KHO VẬN WMS",
            labelVn = "Phòng Kho vận & Cung ứng (6 Kho WMS)",
            shortDescVn = "Quét Barcode/QR Nhập · Xuất · Chuyển kho 6 Kho WMS, Kiểm tra Serial/Lot & Chụp Vận đơn",
            themeTone = "TEAL",
            defaultTab = MOD_WMS_STOCK,
            allowedModules = listOf(MOD_QR_APPROVER, MOD_WMS_STOCK, MOD_FIELD_BBNT),
            isReadOnlyMode = false,
            canPostWmsInOut = true,
            canApprovePayReq = false,
            canCreatePayReq = true,
            canIssueLicensePin = false,
            canManageTrustedDevices = false,
            canManageHrProfiles = false
        )
        "HR_ADMIN" -> DeptMobileProfile(
            deptRole = "HR_ADMIN",
            badgeText = "👥 HÀNH CHÍNH NHÂN SỰ",
            labelVn = "Phòng Hành chính — Nhân sự",
            shortDescVn = "Phân quyền 8 Phòng ban, Quản trị Khóa/Mở Thiết bị Tin cậy từ xa & Hộp việc Hành chính",
            themeTone = "NAVY",
            defaultTab = MOD_HR_DEVICES,
            allowedModules = listOf(MOD_QR_APPROVER, MOD_HR_DEVICES, MOD_EXEC_OVERVIEW),
            isReadOnlyMode = false,
            canPostWmsInOut = false,
            canApprovePayReq = false,
            canCreatePayReq = true,
            canIssueLicensePin = false,
            canManageTrustedDevices = true,
            canManageHrProfiles = true
        )
        "VIEWER" -> DeptMobileProfile(
            deptRole = "VIEWER",
            badgeText = "👁 KIỂM SOÁT (CHỈ XEM)",
            labelVn = "Kiểm soát Nội bộ — Chế độ Chỉ Xem",
            shortDescVn = "Xem bảng tin tiến độ tổng quan (Khóa thao tác thêm/sửa/xóa/phê duyệt)",
            themeTone = "MUTED",
            defaultTab = MOD_EXEC_OVERVIEW,
            allowedModules = listOf(MOD_QR_APPROVER, MOD_EXEC_OVERVIEW),
            isReadOnlyMode = true,
            canPostWmsInOut = false,
            canApprovePayReq = false,
            canCreatePayReq = false,
            canIssueLicensePin = false,
            canManageTrustedDevices = false,
            canManageHrProfiles = false
        )
        else -> DeptMobileProfile(
            deptRole = "CSKH",
            badgeText = "🎧 CHĂM SÓC KH",
            labelVn = "Phòng Chăm sóc Khách hàng & Hỗ trợ",
            shortDescVn = "Tra cứu MST/Khách hàng, Kiểm tra Bảo hành Serial & Hộp việc Nhắc hạn 8h",
            themeTone = "TEAL",
            defaultTab = MOD_SALES_CRM,
            allowedModules = listOf(MOD_QR_APPROVER, MOD_SALES_CRM, MOD_FIELD_BBNT),
            isReadOnlyMode = false,
            canPostWmsInOut = false,
            canApprovePayReq = false,
            canCreatePayReq = false,
            canIssueLicensePin = false,
            canManageTrustedDevices = false,
            canManageHrProfiles = false
        )
    }
}

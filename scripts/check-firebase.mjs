import { readFile } from "node:fs/promises"

const app = new URL("../app/", import.meta.url)
const read = path => readFile(new URL(path, app), "utf8")
const pkg = "vn.edu.course.follow"

async function check() {
  const config = JSON.parse((await read("google-services.json")).replace(/^\uFEFF/, ""))
  const client = config.client.find(c => c.client_info.android_client_info?.package_name === pkg)
  if (!client) return fail("Không có ứng dụng Android khớp " + pkg)
  const expected = {
    project_id: config.project_info.project_id,
    google_app_id: client.client_info.mobilesdk_app_id,
    gcm_defaultSenderId: config.project_info.project_number,
    google_api_key: client.api_key?.[0]?.current_key,
  }
  for (const variant of ["Debug", "Release"]) {
    const xml = await read(`build/generated/res/process${variant}GoogleServices/values/values.xml`)
    for (const [field, value] of Object.entries(expected)) {
      const item = new RegExp(`<string\\b[^>]*\\bname="${field}"[^>]*>([^<]+)</string>`).exec(xml)
      if (!value || item?.[1] !== value) return fail(`${variant} thiếu hoặc không khớp trường ${field}.`)
    }
    console.log(variant + " khớp tệp Android.")
  }

  // Use only Google's fixed, read-only Firebase Auth client endpoint. Never log its URL.
  const url = new URL("https://identitytoolkit.googleapis.com/v1/projects")
  url.searchParams.set("androidPackageName", pkg)
  url.searchParams.set("key", expected.google_api_key)
  const response = await fetch(url, { redirect: "error", signal: AbortSignal.timeout(15000) })
  const result = await response.json()
  if (result.error?.message === "CONFIGURATION_NOT_FOUND") {
    return fail("CONFIGURATION_NOT_FOUND. Kiểm tra dự án và bật Authentication trong Firebase Console. Xem README mục 2.")
  }
  if (!response.ok) return fail(`Firebase Auth trả về HTTP ${response.status}. Kiểm tra cấu hình và giới hạn khóa Android.`)
  if (![expected.project_id, expected.gcm_defaultSenderId].includes(String(result.projectId))) {
    return fail("Không xác nhận được dự án từ phản hồi Firebase Auth.")
  }
  console.log("Đã đọc cấu hình Firebase Auth của đúng dự án. Chưa thử đăng nhập.")
}

function fail(message) {
  console.error(message)
  process.exitCode = 1
}

check().catch(error => fail(error.code === "ENOENT"
  ? "Thiếu tệp Android hoặc tài nguyên Gradle. Chạy các bước trong README mục 2."
  : "Không đọc được tệp hoặc phản hồi Firebase Auth. Kiểm tra định dạng JSON và kết nối Internet."))

# 公开页面只读探测记录（登录页与畅课跳转链）

- 探测日期：2026-12-19。全部是不带账号、不带登录证的只读请求。
- 用途：构建层出题依据。契约层文档 §2.1 写着「具体字段名与参数以官方登录页脚本为准」，这份记录就是核实结果。
- 不含任何账号、登录态与密钥。加密盐的值没有记录，只记长度。

## 一、统一认证登录页

- 地址：`https://ids.chd.edu.cn/authserver/login?service=<教务首页>`。HTTP 200，26228 字节。
- 表单输入框（类型 / 名称 / 标识 / 是否有值）：
  - `hidden` / `_eventId` / `_eventId` / 有值
  - `hidden` / `username` / `username-fido` / 空
  - `hidden` / `responseJson` / `responseJson-fido` / 空
  - `hidden` / `cllt` / `cllt` / 有值
  - `hidden` / `dllt` / `dllt` / 有值
  - `hidden` / `lt` / `lt` / 空
  - `hidden` / `execution` / `execution` / 有值
  - `text` / `username` / `username` / 空
  - `text` / `captcha` / `captcha` / 无
  - `text` / `dynamicCode` / `dynamicCode` / 无
  - `hidden` / `_eventId` / `_eventId` / 有值
  - `hidden` / `cllt` / `cllt` / 有值
  - `hidden` / `dllt` / `dllt` / 有值
  - `hidden` / `lt` / `lt` / 空
  - `hidden` / `-` / `pwdEncryptSalt` / 有值
  - `hidden` / `execution` / `execution` / 有值
  - `text` / `username` / `username` / 空
  - `password` / `passwordText` / `password` / 无
  - `hidden` / `password` / `saltPassword` / 无
  - `text` / `captcha` / `captcha` / 无
  - `checkbox` / `rememberMe` / `rememberMe` / 有值
  - `hidden` / `_eventId` / `_eventId` / 有值
  - `hidden` / `cllt` / `cllt` / 有值
  - `hidden` / `dllt` / `dllt` / 有值
  - `hidden` / `lt` / `lt` / 空
  - `hidden` / `-` / `pwdEncryptSalt` / 有值
  - `hidden` / `execution` / `execution` / 有值
  - `hidden` / `lt` / `lt` / 空
  - `hidden` / `uuid` / `uuid` / 空
  - `hidden` / `cllt` / `-` / 有值
  - `hidden` / `dllt` / `dllt` / 有值
  - `hidden` / `execution` / `-` / 有值
  - `hidden` / `_eventId` / `-` / 有值
  - `hidden` / `rmShown` / `-` / 有值
- 加密盐字段 `pwdEncryptSalt`：16 字符（值不记录）。
- 随机字符串字母表 `$aes_chars`：48 个字符。 内容：`ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678`
- 验证码开关 `captchaSwitch = "2"`（滑块验证码）；连续输错阈值 `_badCredentialsCount = "5"`。
- 页面引用的公开脚本：`/authserver/cusChdTheme/static/common/encrypt.js`、`…/web/js/login.js` 等。

## 二、密码加密（`encrypt.js` 原文）

```js
function encryptPassword(n,f){try{return encryptAES(n,f)}catch(c){}return n}
function encryptAES(n,f){return f?getAesString(randomString(64)+n,f,randomString(16)):n}
function getAesString(n,f,c){f=f.replace(/(^\s+)|(\s+$)/g,"");f=CryptoJS.enc.Utf8.parse(f);c=CryptoJS.enc.Utf8.parse(c);return CryptoJS.AES.encrypt(n,f,{iv:c,mode:CryptoJS.mode.CBC,padding:CryptoJS.pad.Pkcs7}).toString()}
function randomString(n){var f="";for(i=0;i<n;i++)f+=$aes_chars.charAt(Math.floor(Math.random()*aes_chars_len));return f}
```

结论：与契约层 §2.1 的描述一致。密钥是盐去掉首尾空白后的 UTF-8 字节；明文是 64 个随机字符拼上密码；向量是 16 个随机字符；AES-CBC，Pkcs7 填充，输出 Base64。

## 三、验证码预判与提交（`login.js` 原文节选）

```js
function checkNeedCaptcha() { //判断验证码是否一直显示 if (_badCredentialsCount && _badCredentialsCount == 0) { reloadCaptcha(true); return; } var username = $(LOGIN_USERNAME_ID).val().trim(); if (utils.isEmptyStr(username)) { reloadCaptcha(false) return; } $.ajax(contextPath + "/checkNeedCaptcha.htl", { data: { username: username }, cache: false, dataType: "json", success: function (data) { if (data.isNeed) { needCaptcha = true; } else { needCaptcha = false; } reloadCaptcha(needCaptcha); } }); }
```

提交前：$("#saltPassword").val(encryptPassword($(LOGIN_PASSWORD_ID).val(), $("#pwdEncryptSalt").val())); $(LOGIN_PASSWORD_ID).attr("disabled", "disabled")

- 预判接口：`GET /authserver/checkNeedCaptcha.htl?username=<学号>`，返回 JSON，看 `isNeed`。
- 密码经加密后写进隐藏输入框 `saltPassword`（提交名仍是 `password`），可见密码框随后被禁用、不提交。
- 错误提示元素标识：`#showErrorTip`、`#pwdErrorTip`、`#nameErrorTip`；页面有样式类 `form-error`。

## 四、畅课接口未登录时的跳转链

| 跳 | 请求 | 状态 | 去向 |
|---|---|---|---|
| 0 | `course-online.chd.edu.cn/api/radar/rollcalls?api_version=1.1.0` | 302 | 身份服务 `identity.chd.edu.cn/auth/realms/chd/protocol/cas/login?service=<原地址>` |
| 1 | 身份服务 CAS 登录入口 | 303 | `…/realms/chd/broker/cas-client/login?session_code=…&client_id=…&tab_id=…` |
| 2 | 身份服务的统一认证中转入口 | 303 | 统一认证登录页，`service` 指回 `…/broker/cas-client/endpoint?state=…` |
| 3 | 统一认证登录页 | 200 | 停下（未登录） |

- 身份服务是 Keycloak（路径里有 `/auth/realms/<租户>/protocol/cas`、`broker`、`session_code`、`tab_id`）。
- 四跳全是标准跳转，没有需要解析脚本的地方。
- 登录后的部分未验证。预期：统一认证带票回跳身份服务，身份服务再带票回跳畅课，畅课写入会话凭据。
- 涉及三个域名的登录态：畅课域、身份服务域、统一认证域。

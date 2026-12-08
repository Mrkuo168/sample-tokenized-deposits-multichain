# 銀行技術需求與本 Sample 差距分析

本文件把一家國內銀行於存款代幣平台採購中提出的技術需求（以下稱「銀行需求」）整理為可追蹤的需求編號，
並逐項對照本 repo（AWS CDK 無伺服器架構 + Besu／Canton 雙鏈）的現況、差距與待辦。
需求內容已去識別化，只保留技術條件。

- 機器可讀版本：[compliance-matrix.csv](compliance-matrix.csv)
- 正式產品的目標架構（容器化、RKE2／商用 K8s、PostgreSQL、HSM）另見白牌平台 repo 與地端部署規格書；本文件只回答「這個 sample 離需求還差什麼」。

## 符合度定義

| 代號 | 意義 |
|---|---|
| ✅ 符合 | 現況已滿足 |
| 🟡 部分 | 架構方向正確，需補設定、文件或少量開發 |
| 🔴 差距 | 現況不滿足，需新增或改寫 |
| ⚪ 承諾 | 屬流程或交付承諾，於導入時執行 |

## 摘要

本 sample 是 AWS 專屬的參考實作（CDK、Lambda、DynamoDB、API Gateway API Key），
因此與「多雲 + Terraform 1.5.7 + 容器化 + 商用 K8s + PostgreSQL + Java/Vue」等平台型需求有結構性差距。
若要以此 repo 為基礎回應銀行需求，最大的三塊工作是：

1. **部署形態**：Lambda → 容器（同一映像可跑 EKS／AKS／GKE／OpenShift 與 RHEL 9 VM），CDK → Terraform 1.5.7。
2. **資料層**：DynamoDB → PostgreSQL 16+（參數化查詢、稽核表只增不改）。
3. **身分與權限**：API Key + body 內宣告 entity → OAuth 2.0／mTLS + 角色權限（經辦／覆核／稽核／管理）。

## 需求清單與現況

### 部署環境

| ID | 銀行需求 | 本 repo 現況 | 符合度 | 待辦 |
|---|---|---|---|---|
| REQ-01 | 可部署於 Azure／GCP／AWS 任一，依銀行方式管理，**Terraform 1.5.7** | 僅 AWS，IaC 為 CDK（`tokenized-cash/infra/stack.ts`、`besu-private-chain/lib`） | 🔴 | BL-01 Terraform 1.5.7 模組（`required_version = "1.5.7"`，不用 1.6+ 語法） |
| REQ-02 | OS 支援 Windows Server 2025+ 或 **RHEL 9.0+** | Lambda 無 OS 選擇；Besu 節點為 EC2 Auto Scaling | 🟡 | Besu／Canton 節點映像改 RHEL 9；應用改容器後節點 OS 依平台 |
| REQ-03 | DB 支援 Oracle 19c／MS SQL 2022+／**PostgreSQL 16+** | DynamoDB（PITR 已開） | 🔴 | BL-02 資料層改 PostgreSQL 16+；Canton 亦用 PostgreSQL |

### 金鑰、HSM 與網路

| ID | 銀行需求 | 本 repo 現況 | 符合度 | 待辦 |
|---|---|---|---|---|
| REQ-04 | 冷錢包實體 HSM **FIPS 140-2 L3 以上**；說明 **PQC** 因應 | 簽章用 AWS KMS（金鑰不離開 KMS HSM）；管理權限已改 AdminTimelock + multisig/HSM 提案人（#4）；無實體 HSM、無 PQC 規劃 | 🟡 | BL-03 冷金鑰（發行／治理根金鑰）放實體 HSM，建議 FIPS 140-3 L3（140-2 證書已於 2026-09-21 移至 Historical）；簽章層抽象為 PKCS#11／KMS 介面以保留加密敏捷性；建立 CBOM |
| REQ-05 | 雲端內部服務間走 **Private Endpoint／Private Link** | 已有 VPC Interface Endpoint（EventBridge 等）、Besu 經 PrivateLink；API Gateway 為一般端點 | 🟡 | BL-04 API 改 Private API／內部 LB；DynamoDB／KMS／Secrets Manager 全走 VPC Endpoint；Terraform 版本三雲對應 |
| REQ-06 | 非 Private Link 連線需說明路徑、加密、控管 | 未記載 | 🟡 | 文件化：專線／IPsec、mTLS、白名單 |
| REQ-08-1 | **熱錢包 HSM 可部署於雲端 VM** | Lambda 直接呼叫 KMS `Sign` | 🟡 | 簽章服務改為 VM／容器 + 雲端 HSM（CloudHSM／Azure Managed HSM／Cloud HSM）；Canton 原生支援 AWS／GCP KMS，Azure／實體 HSM 需 KMS Driver |

### 開發框架與容器化

| ID | 銀行需求 | 本 repo 現況 | 符合度 | 待辦 |
|---|---|---|---|---|
| REQ-07 | 若交付原始碼：Vue 3.4+、Java、Spring Boot 3.5.9+、JDK 21+、.NET 10 LTS、IIS 10+ | 後端 TypeScript（Lambda），前端 React + Vite，合約 Daml／Solidity | 🔴 | BL-05（視是否交付原始碼）後端改 Java 21 + Spring Boot 4.1.x（3.5 OSS 支援已於 2026-06-30 結束），前端改 Vue 3.5；Daml 需銀行同意例外 |
| REQ-08-2 | 應用層容器化，可跑雲端 VM 與**商用 K8s**，說明支援平台 | Lambda，未容器化 | 🔴 | BL-06 容器化 + Helm／Kustomize；目標 EKS、ROSA、AKS、ARO、GKE、OpenShift、Rancher Prime |
| REQ-08-3 | 容器映像**跨平台可攜** | 無映像 | 🔴 | BL-06 多架構（amd64／arm64）OCI 映像 + 簽章 + SBOM |
| REQ-10 | 提供**第三方元件與授權清單** | 有 package-lock，無 SBOM | 🟡 | BL-07 CI 產出 CycloneDX SBOM 與授權報表 |

### 用戶端與 API

| ID | 銀行需求 | 本 repo 現況 | 符合度 | 待辦 |
|---|---|---|---|---|
| REQ-11 | 支援 Chrome、Edge 最新版 | React Web UI（Chromium 相容） | ✅ | 測試矩陣加入 Edge |
| REQ-12 | 行動 App iOS 15+／Android 10+，裝置綁定、MFA | 無 | 🔴 | 範圍待確認；建議整合銀行既有 App（FIDO2、App Attest／Play Integrity） |
| REQ-13-1 | RESTful API | 有（README「API Endpoints」） | ✅ | — |
| REQ-13-2 | 完整認證與授權 | 僅 `x-api-key`，`entity` 由 body 宣告 | 🔴 | BL-08 OAuth 2.0 Client Credentials／mTLS + 依 entity 與角色授權 |
| REQ-13-3 | 完整 API 文件 | README 表格 | 🟡 | BL-09 OpenAPI 3.1 規格 |
| REQ-13-4 | 交易查詢、通知回傳 | 查詢有（`/instructions`）；通知僅 SNS（FAILED）與 EventBridge | 🟡 | BL-09 Webhook（HMAC 簽章、重送、冪等鍵） |

### 系統安全

| ID | 銀行需求 | 本 repo 現況 | 符合度 | 待辦 |
|---|---|---|---|---|
| REQ-14-1 | 伺服器／節點故障、網路斷線因應 | Lambda／DynamoDB 受管 HA；已知缺口：SUBMITTED 未逾時轉 FAILED、重送可能誤標 FAILED | 🟡 | BL-10 Watcher 逾時與重送冪等修正；多 AZ／DR 文件 |
| REQ-14-2 | TLS 1.2 以上 | API Gateway 預設 TLS 1.2 | ✅ | 自訂網域時明確設定 `SecurityPolicy.TLS_1_2` |
| REQ-14-3 | 參數化查詢防 SQL Injection | DynamoDB 使用 Expression Attribute Values | ✅ | 改 PostgreSQL 時一律參數化並加 SAST 規則 |
| REQ-14-4 | 稽核軌跡：資料項目、留存、讀取；異動須含日期、時間、人員、**變更前、變更後** | 指令有 audit trail（`/instructions/{id}`） | 🟡 | BL-11 新增 actor、before／after、雜湊鏈、保留鎖封存、匯出 |
| REQ-14-5 | 使用者權限控管與設定 | 無使用者角色 | 🔴 | BL-08 角色（經辦／覆核／稽核／管理）、職能分離 |
| REQ-14-6 | 異常操作監控、即時防護、警示、事件處理 | FAILED 時 SNS 通知 | 🟡 | BL-12 頻率／重複／額度異常規則、Kill Switch、事件處理 Runbook |
| REQ-14-7 | 資料加解密機制 | KMS 簽章、DynamoDB 靜態加密、Secrets Manager | ✅ | 文件化；個資欄位信封加密 |
| REQ-14-8 | 備份與回復、所需資源 | DynamoDB PITR | 🟡 | 文件化 RPO／RTO、Canton／Besu 節點備份、回復演練 |
| REQ-14-9 | 輸入欄位檢核防惡意輸入 | 金額解析有測試（`parseAmount.test.ts`） | 🟡 | 所有端點 Schema 驗證、WAF |
| REQ-14-10 | 無法交付原始碼時，上線前附 Checkmarx／Fortify 或第三方檢測報告 | CI：gitleaks、npm audit、semgrep（report only）、checkov、Slither | 🟡 | BL-13 semgrep／checkov 改為中風險以上即失敗；上線前取得 Checkmarx／第三方報告 |

### 維運

| ID | 銀行需求 | 本 repo 現況 | 符合度 | 待辦 |
|---|---|---|---|---|
| REQ-15-1 | 批次排程、監控、異常處理 | FX 自動抓價、對帳概念 | 🟡 | BL-14 日終對帳（鏈上發行量 vs 擔保帳戶）、排程與失敗告警 |
| REQ-15-2 | 備存與歷史資料管理（House Keeping） | DynamoDB TTL 屬性 | 🟡 | 封存策略與保留期（稽核預設 10 年）、Canton Pruning |
| REQ-15-3 | 版本控管與建構管理工具 | Git + GitHub Actions | ✅ | — |
| REQ-15-4 | 文件、問題追蹤、專案、品質管理工具 | GitHub Issues／PR | ✅ | 依銀行工具調整 |

### 開發規範與檢測

| ID | 銀行需求 | 本 repo 現況 | 符合度 | 待辦 |
|---|---|---|---|---|
| REQ-16-1 | 符合銀行開發規範並通過 CodeReview | — | ⚪ | 取得規範後對照 |
| REQ-16-2 | 更版前 Checkmarx、CodeScan 無中風險以上；低風險需評估 | 見 REQ-14-10 | ⚪ | BL-13 |
| REQ-16-3 | 執行壓力測試 | 無 | 🔴 | BL-15 k6／JMeter 腳本與報告 |
| REQ-16-4 | IQ Server 風險指數 < 4 | npm audit（runtime high/critical 失敗） | ⚪ | 以銀行 IQ Server 掃描並修正 |

### 監控

| ID | 銀行需求 | 本 repo 現況 | 符合度 | 待辦 |
|---|---|---|---|---|
| REQ-17-1 | 自有伺服器監控機制或儀表板 | CloudWatch Logs／Metrics（預設） | 🟡 | BL-12 儀表板（指令狀態、鏈同步、KMS 錯誤、延遲） |
| REQ-17-2 | Log 可串接銀行應用日誌平台與資安日誌平台 | CloudWatch Logs | 🟡 | 結構化 JSON 日誌 + 訂閱轉送（Syslog／HEC／CEF） |

## 待辦清單（Backlog）

| BL | 項目 | 對應需求 | 優先 | 備註 |
|---|---|---|---|---|
| BL-01 | Terraform 1.5.7 模組（網路、私有端點、K8s、PostgreSQL、KMS／HSM、帳本 VM） | REQ-01, 05 | P1 | 先做銀行主要雲 |
| BL-02 | 資料層 DynamoDB → PostgreSQL 16+ | REQ-03, 14-3 | P1 | |
| BL-03 | 冷金鑰實體 HSM、加密敏捷性、CBOM、PQC 路線圖 | REQ-04 | P1 | HSM 建議 FIPS 140-3 L3 |
| BL-04 | Private API 與全私有端點 | REQ-05, 06 | P1 | |
| BL-05 | Java 21／Spring Boot + Vue 改寫 | REQ-07 | 視範圍 | 僅在交付原始碼時需要 |
| BL-06 | 容器化、多架構映像、Helm、商用 K8s 驗證 | REQ-08 | P1 | |
| BL-07 | SBOM 與授權報表 | REQ-10 | P2 | |
| BL-08 | OAuth2／mTLS 認證、角色權限、職能分離 | REQ-13-2, 14-5 | P1 | |
| BL-09 | OpenAPI 3.1 + Webhook 通知 | REQ-13-3, 13-4 | P2 | |
| BL-10 | Watcher 逾時與重送冪等修正 | REQ-14-1 | P1 | README 已知缺口 |
| BL-11 | 稽核軌跡 before／after、雜湊鏈、封存 | REQ-14-4 | P1 | |
| BL-12 | 異常偵測規則、Kill Switch、儀表板、日誌轉送 | REQ-14-6, 17 | P2 | |
| BL-13 | SAST／IaC 掃描改為阻擋；Checkmarx／第三方報告 | REQ-14-10, 16-2 | P2 | |
| BL-14 | 日終對帳批次與封存 | REQ-15-1, 15-2 | P2 | |
| BL-15 | 壓力測試 | REQ-16-3 | P2 | 目標 TPS 待銀行確認 |

## 待銀行確認

1. 「冷錢包／熱錢包」在許可制存款代幣下的定義（本文件以發行與治理根金鑰＝冷、線上簽章金鑰＝熱）。
2. 是否交付原始碼（決定 BL-05）。
3. 行動 App 是否在範圍內。
4. 目標雲、Terraform state 後端與模組規範。
5. HSM 是否接受 FIPS 140-3 L3。
6. 稽核資料保留年限、日誌平台與 SIEM 格式。
7. 壓力測試目標（TPS、同時使用者）。
8. Daml 合約是否適用 Checkmarx 規範，或接受專用工具 + 第三方稽核。

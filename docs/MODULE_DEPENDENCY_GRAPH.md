# مخطط اعتماديات الوحدات — WATHIQ PDF STUDIO

يتبع المشروع بنية **Directed Acyclic Graph (DAG)** خالية تماماً من أي اعتماد دائري بين الوحدات.

```mermaid
flowchart TD
    APP[":app"]
    F_HOME[":feature:home"]
    F_READER[":feature:reader"]
    F_ORG[":feature:organizer"]
    F_SET[":feature:settings"]

    C_DESIGN[":core:designsystem"]
    C_DB[":core:database"]
    C_STORE[":core:storage"]
    C_SEC[":core:security"]
    C_PDF[":core:pdf-engine"]
    C_COMMON[":core:common"]

    APP --> F_HOME & F_READER & F_ORG & F_SET
    APP --> C_DESIGN & C_DB & C_STORE & C_SEC & C_PDF & C_COMMON

    F_HOME --> C_DESIGN & C_DB & C_STORE & C_COMMON
    F_READER --> C_DESIGN & C_PDF & C_STORE & C_COMMON
    F_ORG --> C_DESIGN & C_PDF & C_SEC & C_STORE & C_COMMON
    F_SET --> C_DESIGN & C_STORE & C_COMMON

    C_DESIGN --> C_COMMON
    C_DB --> C_COMMON
    C_STORE --> C_COMMON
    C_SEC --> C_PDF & C_COMMON
    C_PDF --> C_COMMON
```

## قواعد الاعتماد المعتمدة
1. **لا توجد وحدة `feature:*` تعتمد على وحدة `feature:*` أخرى.**
2. **وحدة `:core:common` لا تعتمد على أي وحدة داخلية.**
3. **وحدات المحركات والعقود (`:core:pdf-engine`, `:core:security`) لا تعتمد على واجهة المستخدم أو قاعدة البيانات.**

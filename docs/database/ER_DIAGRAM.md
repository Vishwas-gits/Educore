# EduCore — Entity-Relationship Diagram (11 Core Tables)

## Mermaid ER Diagram

```mermaid
erDiagram
    DEPARTMENTS ||--o{ SECTIONS : "organizes"
    BATCHES ||--o{ SECTIONS : "groups"
    DEPARTMENTS ||--o{ STUDENTS : "enrolls"
    SECTIONS ||--o{ STUDENTS : "permanently_assigns"
    STUDENTS ||--o{ ENROLLMENTS : "has_history"
    SEMESTERS ||--o{ ENROLLMENTS : "schedules"
    DEPARTMENTS ||--o{ DEPARTMENT_SUBJECTS : "defines_curriculum"
    SUBJECTS ||--o{ DEPARTMENT_SUBJECTS : "mapped_in"
    ENROLLMENTS ||--o{ STUDENT_ARREARS : "records"
    DEPARTMENT_SUBJECTS ||--o{ STUDENT_ARREARS : "subject_arrear"
    USERS ||--o{ STUDENT_ARREARS : "reports_or_clears"
    USERS ||--o{ AUDIT_LOG : "performs"

    DEPARTMENTS {
        NUMBER department_id PK
        VARCHAR2 department_code UK
        VARCHAR2 department_name UK
    }
    BATCHES {
        NUMBER batch_id PK
        NUMBER admission_year UK
        NUMBER graduation_year UK
        VARCHAR2 status
    }
    SECTIONS {
        NUMBER section_id PK
        NUMBER department_id FK
        NUMBER batch_id FK
        VARCHAR2 section_name
        NUMBER capacity
        VARCHAR2 status
    }
    STUDENTS {
        NUMBER student_id PK
        VARCHAR2 register_number UK
        VARCHAR2 student_name
        VARCHAR2 email UK
        VARCHAR2 phone
        DATE date_of_birth
        NUMBER department_id FK
        NUMBER section_id FK
        VARCHAR2 status
    }
    SEMESTERS {
        NUMBER semester_id PK
        NUMBER semester_number
        VARCHAR2 academic_year
        VARCHAR2 term
    }
    ENROLLMENTS {
        NUMBER enrollment_id PK
        NUMBER student_id FK
        NUMBER semester_id FK
        DATE enrollment_date
        VARCHAR2 status
    }
    USERS {
        NUMBER user_id PK
        VARCHAR2 username UK
        VARCHAR2 password_hash
        VARCHAR2 user_role
    }
    AUDIT_LOG {
        NUMBER log_id PK
        NUMBER user_id FK
        VARCHAR2 action_type
        VARCHAR2 table_name
        NUMBER record_id
        TIMESTAMP action_time
    }
    SUBJECTS {
        NUMBER subject_id PK
        VARCHAR2 subject_code UK
        VARCHAR2 subject_name
        NUMBER credits
        VARCHAR2 status
    }
    DEPARTMENT_SUBJECTS {
        NUMBER department_subject_id PK
        NUMBER department_id FK
        NUMBER subject_id FK
        NUMBER semester_number
        VARCHAR2 status
    }
    STUDENT_ARREARS {
        NUMBER arrear_id PK
        NUMBER enrollment_id FK
        NUMBER department_subject_id FK
        VARCHAR2 arrear_status
        DATE reported_date
        DATE cleared_date
        NUMBER reported_by FK
        NUMBER cleared_by FK
        VARCHAR2 remarks
    }
```

## Normalization (1NF -> 2NF -> 3NF)

1. **1NF (Atomic Values & Identity Keys)**: Every table has an Oracle `GENERATED ALWAYS AS IDENTITY` surrogate primary key; no repeating groups or multi-valued attributes exist.
2. **2NF (No Partial Dependencies)**: Every non-key column depends on the whole primary key; junction tables (`ENROLLMENTS`, `DEPARTMENT_SUBJECTS`, `STUDENT_ARREARS`) enforce natural composite uniqueness via `UNIQUE` constraints.
3. **3NF (No Transitive Dependencies)**:
   - `STUDENTS` stores `section_id` rather than duplicating `batch_id` (batch is derived via `STUDENTS -> SECTIONS -> BATCHES`).
   - `STUDENT_ARREARS` references `enrollment_id` rather than duplicating `student_id` or `semester_id` (student and semester are derived via `STUDENT_ARREARS -> ENROLLMENTS`).
   - `SECTIONS` defines `UNIQUE (section_id, department_id)` so `STUDENTS` enforces composite FK `(section_id, department_id) REFERENCES SECTIONS(section_id, department_id)`, preventing cross-department section assignment without redundancy.
   - Common subjects (e.g., Engineering Mathematics I, Programming in C) live once in `SUBJECTS` and are mapped to multiple departments via `DEPARTMENT_SUBJECTS`.

# EduCore — Entity-Relationship (ER) Diagram

## Visual ER Diagram (Mermaid)

```mermaid
erDiagram
    DEPARTMENTS ||--o{ STUDENTS : "has (1:N)"
    STUDENTS ||--o{ ENROLLMENTS : "tracks history (1:N)"
    SEMESTERS ||--o{ ENROLLMENTS : "contains (1:N)"
    USERS ||--o{ AUDIT_LOG : "records actions (1:N)"

    DEPARTMENTS {
        NUMBER department_id PK "IDENTITY"
        VARCHAR2_12 department_code UK "NOT NULL"
        VARCHAR2_100 department_name UK "NOT NULL"
    }

    STUDENTS {
        NUMBER student_id PK "IDENTITY"
        VARCHAR2_24 register_number UK "NOT NULL"
        VARCHAR2_100_CHAR student_name "NOT NULL, TRIM CHECK"
        VARCHAR2_150 email UK "NOT NULL"
        VARCHAR2_16 phone "NULLABLE"
        DATE date_of_birth "NULLABLE"
        NUMBER department_id FK "NOT NULL -> DEPARTMENTS"
        VARCHAR2_10 status "NOT NULL, DEFAULT ACTIVE"
    }

    SEMESTERS {
        NUMBER semester_id PK "IDENTITY"
        NUMBER semester_number UK "NOT NULL, CHECK 1..8"
        VARCHAR2_9 academic_year UK "NOT NULL"
        VARCHAR2_12 term UK "NOT NULL"
    }

    ENROLLMENTS {
        NUMBER enrollment_id PK "IDENTITY"
        NUMBER student_id FK "NOT NULL -> STUDENTS"
        NUMBER semester_id FK "NOT NULL -> SEMESTERS"
        DATE enrollment_date "NOT NULL, DEFAULT SYSDATE"
        VARCHAR2_12 status "NOT NULL, ACTIVE|COMPLETED|WITHDRAWN"
    }

    USERS {
        NUMBER user_id PK "IDENTITY"
        VARCHAR2_60 username UK "NOT NULL"
        VARCHAR2_255 password_hash "NOT NULL"
        VARCHAR2_10 user_role "NOT NULL, ADMIN|STAFF"
    }

    AUDIT_LOG {
        NUMBER log_id PK "IDENTITY"
        NUMBER user_id FK "NOT NULL -> USERS"
        VARCHAR2_12 action_type "NOT NULL"
        VARCHAR2_60 table_name "NOT NULL"
        NUMBER record_id "NOT NULL"
        TIMESTAMP action_time "NOT NULL, DEFAULT SYSTIMESTAMP"
    }
```

---

## Relationships & Cardinalities

| Parent Table | Child Table | Cardinality | Foreign Key | Business Rule |
|---|---|---|---|---|
| `DEPARTMENTS` | `STUDENTS` | `1 : N` (One-to-Many) | `students.department_id -> departments.department_id` | A department can have 0, 1, or many students (e.g., `ECE` = 0, `CSE` = 100). Each student belongs to exactly one department. |
| `STUDENTS` | `ENROLLMENTS` | `1 : N` (One-to-Many) | `enrollments.student_id -> students.student_id` | A student can have multiple enrollment records across semesters (academic history), or 0 enrollments when newly registered. |
| `SEMESTERS` | `ENROLLMENTS` | `1 : N` (One-to-Many) | `enrollments.semester_id -> semesters.semester_id` | Each semester term can have 0 or many student enrollments. Together, `STUDENTS` and `SEMESTERS` form a resolved Many-to-Many (`M:N`) relationship via `ENROLLMENTS`. |
| `USERS` | `AUDIT_LOG` | `1 : N` (One-to-Many) | `audit_log.user_id -> users.user_id` | One authenticated application user (`ADMIN` or `STAFF`) can generate many audit log entries. |

---

## Why a Student Can Have Multiple `COMPLETED` Enrollments but Only One `ACTIVE` Enrollment

In `database/01_schema.sql`, two mechanisms work together on the `ENROLLMENTS` table:

1. **Composite Unique Constraint `UNIQUE (student_id, semester_id)`**:
   - Allows the same `student_id` to appear in multiple rows for **different** semesters (e.g., Semester 1 `COMPLETED`, Semester 2 `COMPLETED`, Semester 3 `ACTIVE`).
   - Prevents enrolling the same student twice in the exact same semester.

2. **Function-Based Unique Index `one_active_per_student`**:
   ```sql
   CREATE UNIQUE INDEX one_active_per_student ON enrollments
     (CASE WHEN status = 'ACTIVE' THEN student_id END);
   ```
   - When `status = 'ACTIVE'`, the `CASE` expression evaluates to `student_id`. Because the index is `UNIQUE`, Oracle rejects a second `'ACTIVE'` row for the same `student_id` with `ORA-00001`.
   - When `status = 'COMPLETED'` or `'WITHDRAWN'`, the `CASE` expression evaluates to `NULL`. In Oracle B-tree unique indexes, **all-`NULL` index keys are not indexed**, so a student can have unlimited `'COMPLETED'` (or `'WITHDRAWN'`) historical rows without violating uniqueness!

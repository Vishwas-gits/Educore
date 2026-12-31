# EduCore — Data Dictionary

All six tables are owned by the dedicated `EDUCORE` schema inside `FREEPDB1` (Oracle AI Database 26ai Free).

---

## 1. `DEPARTMENTS`

| Table Name | Column Name | Data Type | Size | Primary Key | Foreign Key | Nullable | Unique | Default Value | Purpose |
|---|---|---|---|---|---|---|---|---|---|
| `DEPARTMENTS` | `DEPARTMENT_ID` | `NUMBER` | Identity | Yes (PK) | No | No (`NOT NULL`) | Yes (PK) | `GENERATED ALWAYS AS IDENTITY` | Surrogate primary key uniquely identifying each department |
| `DEPARTMENTS` | `DEPARTMENT_CODE` | `VARCHAR2` | `12` | No | No | No (`NOT NULL`) | Yes (`UNIQUE`) | None | Short department code used in UI & queries (e.g., `CSE`, `ECE`) |
| `DEPARTMENTS` | `DEPARTMENT_NAME` | `VARCHAR2` | `100` | No | No | No (`NOT NULL`) | Yes (`UNIQUE`) | None | Full official name of the academic department |

---

## 2. `STUDENTS`

| Table Name | Column Name | Data Type | Size | Primary Key | Foreign Key | Nullable | Unique | Default Value | Purpose |
|---|---|---|---|---|---|---|---|---|---|
| `STUDENTS` | `STUDENT_ID` | `NUMBER` | Identity | Yes (PK) | No | No (`NOT NULL`) | Yes (PK) | `GENERATED ALWAYS AS IDENTITY` | Surrogate primary key for internal joins and FK references |
| `STUDENTS` | `REGISTER_NUMBER` | `VARCHAR2` | `24` | No | No | No (`NOT NULL`) | Yes (`UNIQUE`) | None | College registration number (normalized uppercase, e.g., `CSE001`) |
| `STUDENTS` | `STUDENT_NAME` | `VARCHAR2` | `100 CHAR` | No | No | No (`NOT NULL`) | No | None | Full student name; `CHECK (TRIM(student_name) IS NOT NULL)` blocks whitespace-only input |
| `STUDENTS` | `EMAIL` | `VARCHAR2` | `150` | No | No | No (`NOT NULL`) | Yes (`UNIQUE`) | None | Unique student email address (normalized lowercase) |
| `STUDENTS` | `PHONE` | `VARCHAR2` | `16` | No | No | Yes | No | `NULL` | Optional contact phone number |
| `STUDENTS` | `DATE_OF_BIRTH` | `DATE` | Date | No | No | Yes | No | `NULL` | Optional student date of birth |
| `STUDENTS` | `DEPARTMENT_ID` | `NUMBER` | — | No | Yes (`DEPARTMENTS.DEPARTMENT_ID`) | No (`NOT NULL`) | No | None | Links student to their assigned academic department |
| `STUDENTS` | `STATUS` | `VARCHAR2` | `10` | No | No | No (`NOT NULL`) | No | `'ACTIVE'` | Account lifecycle status (`CHECK (status IN ('ACTIVE','INACTIVE'))`) |

---

## 3. `SEMESTERS`

| Table Name | Column Name | Data Type | Size | Primary Key | Foreign Key | Nullable | Unique | Default Value | Purpose |
|---|---|---|---|---|---|---|---|---|---|
| `SEMESTERS` | `SEMESTER_ID` | `NUMBER` | Identity | Yes (PK) | No | No (`NOT NULL`) | Yes (PK) | `GENERATED ALWAYS AS IDENTITY` | Surrogate primary key for semester records |
| `SEMESTERS` | `SEMESTER_NUMBER` | `NUMBER` | — | No | No | No (`NOT NULL`) | Composite (`UK`) | None | B.E. semester number restricted by `CHECK (semester_number IN (1,2,3,4,5,6,7,8))` |
| `SEMESTERS` | `ACADEMIC_YEAR` | `VARCHAR2` | `9` | No | No | No (`NOT NULL`) | Composite (`UK`) | None | Academic year label (e.g., `2026-2027`) |
| `SEMESTERS` | `TERM` | `VARCHAR2` | `12` | No | No | No (`NOT NULL`) | Composite (`UK`) | None | Academic term label (e.g., `ODD`, `EVEN`) |

*Composite Unique Constraint:* `UNIQUE (semester_number, academic_year, term)` prevents duplicate semester definitions.

---

## 4. `ENROLLMENTS`

| Table Name | Column Name | Data Type | Size | Primary Key | Foreign Key | Nullable | Unique | Default Value | Purpose |
|---|---|---|---|---|---|---|---|---|---|
| `ENROLLMENTS` | `ENROLLMENT_ID` | `NUMBER` | Identity | Yes (PK) | No | No (`NOT NULL`) | Yes (PK) | `GENERATED ALWAYS AS IDENTITY` | Surrogate primary key for each enrollment history row |
| `ENROLLMENTS` | `STUDENT_ID` | `NUMBER` | — | No | Yes (`STUDENTS.STUDENT_ID`) | No (`NOT NULL`) | Composite (`UK`) + Partial Active Index | None | Student being enrolled |
| `ENROLLMENTS` | `SEMESTER_ID` | `NUMBER` | — | No | Yes (`SEMESTERS.SEMESTER_ID`) | No (`NOT NULL`) | Composite (`UK`) | None | Semester in which the student is enrolled |
| `ENROLLMENTS` | `ENROLLMENT_DATE` | `DATE` | Date | No | No | No (`NOT NULL`) | No | `SYSDATE` | Date the enrollment was recorded |
| `ENROLLMENTS` | `STATUS` | `VARCHAR2` | `12` | No | No | No (`NOT NULL`) | Partial Active Index | None | Enrollment state: `CHECK (status IN ('ACTIVE','COMPLETED','WITHDRAWN'))` |

*Special Constraints:*
- `UNIQUE (student_id, semester_id)` — prevents duplicate enrollment in the same semester.
- `CREATE UNIQUE INDEX one_active_per_student ON enrollments (CASE WHEN status='ACTIVE' THEN student_id END)` — enforces at most one `ACTIVE` enrollment per student while allowing unlimited `COMPLETED` / `WITHDRAWN` history.

---

## 5. `USERS`

| Table Name | Column Name | Data Type | Size | Primary Key | Foreign Key | Nullable | Unique | Default Value | Purpose |
|---|---|---|---|---|---|---|---|---|---|
| `USERS` | `USER_ID` | `NUMBER` | Identity | Yes (PK) | No | No (`NOT NULL`) | Yes (PK) | `GENERATED ALWAYS AS IDENTITY` | Surrogate primary key for application users |
| `USERS` | `USERNAME` | `VARCHAR2` | `60` | No | No | No (`NOT NULL`) | Yes (`UNIQUE`) | None | Application login username |
| `USERS` | `PASSWORD_HASH` | `VARCHAR2` | `255` | No | No | No (`NOT NULL`) | No | None | Salted cryptographic password hash (never plaintext) |
| `USERS` | `USER_ROLE` | `VARCHAR2` | `10` | No | No | No (`NOT NULL`) | No | None | Authorization role: `CHECK (user_role IN ('ADMIN','STAFF'))` |

---

## 6. `AUDIT_LOG`

| Table Name | Column Name | Data Type | Size | Primary Key | Foreign Key | Nullable | Unique | Default Value | Purpose |
|---|---|---|---|---|---|---|---|---|---|
| `AUDIT_LOG` | `LOG_ID` | `NUMBER` | Identity | Yes (PK) | No | No (`NOT NULL`) | Yes (PK) | `GENERATED ALWAYS AS IDENTITY` | Surrogate primary key for audit trail entries |
| `AUDIT_LOG` | `USER_ID` | `NUMBER` | — | No | Yes (`USERS.USER_ID`) | No (`NOT NULL`) | No | None | Authenticated application user who performed the action |
| `AUDIT_LOG` | `ACTION_TYPE` | `VARCHAR2` | `12` | No | No | No (`NOT NULL`) | No | None | Operation type (e.g., `PROMOTE`, `CREATE`, `UPDATE`, `DELETE`) |
| `AUDIT_LOG` | `TABLE_NAME` | `VARCHAR2` | `60` | No | No | No (`NOT NULL`) | No | None | Name of the affected table (e.g., `ENROLLMENTS`) |
| `AUDIT_LOG` | `RECORD_ID` | `NUMBER` | — | No | No | No (`NOT NULL`) | No | None | Primary key value of the affected row |
| `AUDIT_LOG` | `ACTION_TIME` | `TIMESTAMP` | Default (6) | No | No | No (`NOT NULL`) | No | `SYSTIMESTAMP` | Exact timestamp when the action occurred |

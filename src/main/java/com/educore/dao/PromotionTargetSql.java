package com.educore.dao;

/** Shared by the directory and dashboard. The active semester must be aliased as t. */
public final class PromotionTargetSql {
    private PromotionTargetSql() {}

    public static final String EXISTS = """
            EXISTS (
                        SELECT 1
                        FROM semesters tgt
                        WHERE tgt.semester_number = t.semester_number + 1
                          AND tgt.term = CASE WHEN MOD(t.semester_number + 1, 2) = 1 THEN 'ODD' ELSE 'EVEN' END
                          AND tgt.academic_year = CASE
                              WHEN MOD(t.semester_number, 2) = 1 THEN t.academic_year
                              ELSE TO_CHAR(TO_NUMBER(SUBSTR(t.academic_year, 1, 4)) + 1) || '-' ||
                                   TO_CHAR(TO_NUMBER(SUBSTR(t.academic_year, 1, 4)) + 2)
                          END
                    )
            """;
}

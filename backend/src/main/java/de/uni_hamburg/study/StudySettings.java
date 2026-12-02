package de.uni_hamburg.study;

import jakarta.persistence.*;

@Entity
@Table(name = "study_settings")
class StudySettings {
    @Id Integer id;
    boolean explanationEnabled;
    boolean realMode;

    protected StudySettings() {}
}

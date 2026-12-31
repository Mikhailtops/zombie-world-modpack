package dev.zombieworld.skills;

public enum SkillBranch {
    NONE, ASSAULT, SCOUT, MEDIC, ENGINEER;

    public String translationKey() {
        return "skill.zombieworld." + name().toLowerCase(java.util.Locale.ROOT);
    }
}

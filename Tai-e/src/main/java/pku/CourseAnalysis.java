package pku;

import pascal.taie.analysis.ProgramAnalysis;
import pascal.taie.config.AnalysisConfig;

/** Tai-e entry for the combined sign and points-to analysis. */
public class CourseAnalysis extends ProgramAnalysis<CourseResult> {
    public static final String ID = "pku-static";

    public CourseAnalysis(AnalysisConfig config) {
        super(config);
    }

    @Override
    public CourseResult analyze() {
        if (pascal.taie.World.get().getMainMethod() == null) {
            throw new IllegalArgumentException("Expected a public static void main(String[] args) entry");
        }
        var analysis = new CombinedAnalysis();
        var result = analysis.analyze();
        result.write(StaticReport.render(analysis));
        return result;
    }
}

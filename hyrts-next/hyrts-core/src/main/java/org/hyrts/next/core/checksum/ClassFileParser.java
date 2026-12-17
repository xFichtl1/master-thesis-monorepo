/* Parses raw class-file bytes into a ClassSummary with ASM */
package org.hyrts.next.core.checksum;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.model.MethodKey;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ClassFileParser {

    private final SmartChecksum smartChecksum;

    public ClassFileParser() {
        this(new SmartChecksum());
    }

    public ClassFileParser(CoverageLevel coverageLevel) {
        this(new SmartChecksum(Sha256ChecksumFunction.FACTORY,
                coverageLevel != null && coverageLevel.satisfies(CoverageLevel.BLOCK)));
    }

    public ClassFileParser(SmartChecksum smartChecksum) {
        this.smartChecksum = smartChecksum;
    }

    public ClassSummary parse(byte[] classBytes) {
        SmartChecksum.Result result = smartChecksum.compute(classBytes);

        List<MethodKey> overridableInstanceMethods = new ArrayList<>();
        for (Map.Entry<MethodKey, MethodChecksum> entry : result.methodChecksums().entrySet()) {
            MethodKey method = entry.getKey();
            boolean isInitializer = method.name().equals("<init>") || method.name().equals("<clinit>");

            if (!entry.getValue().isStatic() && !entry.getValue().isPrivate() && !isInitializer) {
                overridableInstanceMethods.add(method);
            }
        }

        return new ClassSummary(result.className(), result.superName(), result.interfaces(),
                overridableInstanceMethods, result.headerChecksumHex(), result.wholeFileChecksumHex(),
                result.methodChecksums());
    }
}

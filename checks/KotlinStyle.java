// Additional Android style rules for the Kotlin syntax tree bundled with ktlint 1.8.0.
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles;
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment;
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer;
import org.jetbrains.kotlin.com.intellij.psi.PsiComment;
import org.jetbrains.kotlin.com.intellij.psi.PsiElement;
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.kotlin.config.CompilerConfiguration;
import org.jetbrains.kotlin.psi.*;

class KotlinStyle {
    private final Path file;
    private final String source;
    private int errors;

    KotlinStyle(Path file, String source) {
        this.file = file;
        this.source = source;
    }

    private void report(int offset, String reason) {
        long line = source.substring(0, offset).chars().filter(c -> c == '\n').count() + 1;
        System.err.printf("%s:%d: %s%n", file, line, reason);
        errors++;
    }

    private void requireBlock(KtExpression body) {
        if (body != null && !(body instanceof KtBlockExpression)) {
            report(body.getTextOffset(), "Use braces around this body.");
        }
    }

    private void visit(PsiElement node) {
        if (node instanceof KtLoopExpression loop) {
            requireBlock(loop.getBody());
        } else if (node instanceof KtIfExpression cond
                && (cond.getText().contains("\n") || cond.getElse() instanceof KtIfExpression)) {
            requireBlock(cond.getThen());
            if (!(cond.getElse() instanceof KtIfExpression)) {
                requireBlock(cond.getElse());
            }
        } else if (node instanceof KtWhenEntry branch && branch.getText().contains("\n")) {
            requireBlock(branch.getExpression());
        } else if ((node instanceof KtBlockExpression || node instanceof KtLambdaExpression)
                && node.getText().matches("\\{[ \\t]*\\}")) {
            report(node.getTextOffset(), "Place the closing brace of an empty block on its own line.");
        }
        for (PsiElement child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            visit(child);
        }
    }

    // ktlint handles ordinary comments. Reviewers decide whether a long URL or a
    // shell command in a comment needs the Android guide's length exception.
    private void checkLines(KtFile syntax) {
        int offset = 0;
        for (String line : source.split("\n", -1)) {
            if (line.codePointCount(0, line.length()) > 100
                    && !line.startsWith("package ") && !line.startsWith("import ")) {
                int first = offset + line.length() - line.stripLeading().length();
                int last = offset + line.length() - 1;
                PsiComment start = PsiTreeUtil.getParentOfType(syntax.findElementAt(first), PsiComment.class, false);
                PsiComment end = PsiTreeUtil.getParentOfType(syntax.findElementAt(last), PsiComment.class, false);
                if (start == null || start != end) report(offset, "Wrap this line at 100 columns.");
            }
            offset += line.length() + 1;
        }
    }

    public static void main(String[] args) throws IOException {
        var disposable = Disposer.newDisposable();
        int errors = 0;
        try {
            var environment = KotlinCoreEnvironment.createForProduction(disposable,
                    new CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES);
            var factory = new KtPsiFactory(environment.getProject(), false);
            for (String name : args) {
                Path file = Path.of(name);
                var check = new KotlinStyle(file, Files.readString(file, StandardCharsets.UTF_8));
                KtFile syntax = factory.createFile(file.getFileName().toString(), check.source);
                check.checkLines(syntax);
                check.visit(syntax);
                errors += check.errors;
            }
        } finally {
            Disposer.dispose(disposable);
        }
        if (errors != 0) System.exit(1);
    }
}

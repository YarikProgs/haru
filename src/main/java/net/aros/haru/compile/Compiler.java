package net.aros.haru.compile;

import net.aros.haru.ast.Expr;
import net.aros.haru.ast.Program;
import net.aros.haru.ast.Stmt;
import net.aros.haru.ast.TextPart;
import net.aros.haru.diagnostic.DiagnosticCollector;
import net.aros.haru.diagnostic.SourceSpan;
import net.aros.haru.lex.Token;
import net.aros.haru.lex.TokenType;
import net.aros.haru.parse.ParsedText;
import net.aros.haru.translation.TranslationFile;
import net.aros.haru.translation.TranslationMerger;
import net.aros.haru.value.Value;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

public class Compiler implements Expr.Visitor, Stmt.Visitor {
    private final List<Instruction> instructions = new ArrayList<>();
    private final DiagnosticCollector diagnosticCollector;
    private final Program program;
    private final Map<String, Integer> slots = new HashMap<>();
    private final Map<String, Integer> functionSlots = new HashMap<>();
    private final List<String> literals = new ArrayList<>();
    private final Map<String, Value> exports = new HashMap<>();
    private final Map<String, PendingBlock> pendingBlocks = new LinkedHashMap<>();
    private int visibleSlots = Integer.MAX_VALUE;
    private final Map<String, Integer> blockAddresses = new HashMap<>();
    private final List<DoSite> doSites = new ArrayList<>();
    private final TranslationMerger translationMerger;
    private int textCount = 0;
    private boolean compilationFailed = false;

    public Compiler(DiagnosticCollector diagnosticCollector, Program program, @Nullable TranslationFile oldTranslationFile) {
        this.diagnosticCollector = diagnosticCollector;
        this.program = program;
        this.translationMerger = new TranslationMerger(oldTranslationFile);
    }

    public CompiledProgram compile() {
        for (Stmt stmt : program.statements()) {
            visit(stmt);
        }
        emit(Instruction.End.INSTANCE);
        patchBlocksAndDos();
        if (compilationFailed) return null;
        return new CompiledProgram(
                instructions.toArray(Instruction[]::new),
                translationMerger.merge(),
                literals.toArray(String[]::new),
                Collections.unmodifiableMap(exports),
                Collections.unmodifiableMap(slots),
                Collections.unmodifiableMap(functionSlots)
        );
    }

    private void patchBlocksAndDos() {
        var firstCalls = firstCallSlots();
        pendingBlocks.forEach((name, block) -> {
            visibleSlots = Math.min(block.slotCount(), firstCalls.getOrDefault(name, slots.size()));
            blockAddresses.put(name, instructions.size());
            compileBlock(block.body());
            emit(Instruction.Return.INSTANCE);
        });
        for (DoSite site : doSites) {
            Token name = site.call().namedBlock();
            Integer target = blockAddresses.get(name.lexeme());
            if (target == null) {
                diagnosticCollector.error("Unknown block: '" + name.lexeme() + "'", name.span());
                compilationFailed = true;
                continue;
            }
            instructions.set(site.index(), new Instruction.DoBlock(target));
        }
    }

    // Top-level calls are in source order. A block and all its callees can only
    // rely on slots initialized by the first call, even when compiled later.
    private Map<String, Integer> firstCallSlots() {
        Map<String, Integer> firstCalls = new HashMap<>();
        Deque<Stmt> pending = new ArrayDeque<>();
        for (DoSite site : doSites) {
            pending.add(site.call());
            while (!pending.isEmpty()) {
                switch (pending.removeFirst()) {
                    case Stmt.Do call -> {
                        String name = call.namedBlock().lexeme();
                        var block = pendingBlocks.get(name);
                        if (block != null && firstCalls.putIfAbsent(name, site.slotCount()) == null)
                            pending.addAll(block.body().stmts());
                    }
                    case Stmt.If branch -> {
                        pending.addAll(branch.then().stmts());
                        if (branch.orElse() != null) pending.addAll(branch.orElse().stmts());
                    }
                    default -> {}
                }
            }
        }
        return firstCalls;
    }

    private int addTextPart(@NotNull ParsedText text) {
        translationMerger.addText(text);
        return textCount++;
    }

    private int addLiteral(String s) {
        if (literals.contains(s))
            return literals.indexOf(s);
        int index = literals.size();
        literals.add(s);
        return index;
    }

    private @Nullable Integer resolveVariable(String name, SourceSpan span) {
        Integer slot = slots.get(name);
        if (slot != null && slot < visibleSlots) return slot;
        diagnosticCollector.error("Unknown variable: '" + name + "'", span);
        compilationFailed = true;
        return null;
    }

    private void checkPlaceholders(TextPart part, SourceSpan span) {
        switch (part) {
            case TextPart.Placeholder placeholder -> resolveVariable(placeholder.name(), span);
            case TextPart.BiTag tag -> checkPlaceholders(tag.inner(), span);
            case TextPart.Parts parts -> parts.parts().forEach(child -> checkPlaceholders(child, span));
            default -> {}
        }
    }

    @Override
    public void visitVariable(Expr.@NotNull Variable expr) {
        Integer slot = resolveVariable(expr.name().lexeme(), expr.span());
        if (slot != null) emit(new Instruction.Load(slot));
    }

    @Override
    public void visitLiteral(Expr.@NotNull Literal expr) {
        emit(new Instruction.PushConst(packValue(expr)));
    }

    @Override
    public void visitExprStmt(Stmt.@NotNull ExprStmt stmt) {
        if (stmt.expr().isPure()) {
            diagnosticCollector.warn("statement doesn't do anything", stmt.expr().span());
            var pos = stmt.span().end();
            diagnosticCollector.hint("If you wanted to create a line, add ',' here", SourceSpan.dot(pos.line(), pos.column() + 1));
        }
        visit(stmt.expr());
        emit(Instruction.Pop.INSTANCE);
    }

    @Override
    public void visitEnd(Stmt.End stmt) {
        emit(Instruction.End.INSTANCE);
    }

    @Override
    public void visitNamedBlock(Stmt.@NotNull NamedBlock stmt) {
        String name = stmt.name().lexeme();
        if (pendingBlocks.containsKey(name)) {
            diagnosticCollector.error("Block '" + name + "' already defined", stmt.name().span());
            compilationFailed = true;
            return;
        }
        pendingBlocks.put(name, new PendingBlock(stmt.block(), slots.size()));
    }

    @Override
    public void visitDo(Stmt.@NotNull Do stmt) {
        emit(new Instruction.DoBlock(-1));
        doSites.add(new DoSite(instructions.size() - 1, stmt, slots.size()));
    }

    @Override
    public void visitCall(Expr.@NotNull Call expr) {
        for (Expr arg : expr.args()) {
            visit(arg);
        }
        Token callee = expr.callee();
        int slot = functionSlots.computeIfAbsent(callee.lexeme(), ignored -> functionSlots.size());
        emit(new Instruction.Call(slot, expr.args().size()));
    }

    @Override
    public void visitBinary(Expr.@NotNull Binary expr) {
        visit(expr.lhs());
        if (expr.op().type() == TokenType.AND || expr.op().type() == TokenType.OR) {
            compileShortCircuit(expr);
            return;
        }
        visit(expr.rhs());

        switch (expr.op().type()) {
            case PLUS -> emit(Instruction.Add.INSTANCE);
            case MINUS -> {
                emit(Instruction.Negate.INSTANCE);
                emit(Instruction.Add.INSTANCE);
            }
            case STAR -> emit(Instruction.Multiply.INSTANCE);
            case SLASH -> emit(Instruction.Divide.INSTANCE);
            case LESS -> emit(Instruction.Less.INSTANCE);
            case LESS_EQUAL -> emit(Instruction.LessEqual.INSTANCE);
            case GREATER -> emit(Instruction.Greater.INSTANCE);
            case GREATER_EQUAL -> emit(Instruction.GreaterEqual.INSTANCE);
            case EQUAL_EQUAL -> emit(Instruction.Equal.INSTANCE);
            case NOT_EQUAL -> {
                emit(Instruction.Equal.INSTANCE);
                emit(Instruction.Invert.INSTANCE);
            }
            default -> throw new IllegalStateException("Unknown binary operator: " + expr.op().lexeme());
        }
    }

    private void compileShortCircuit(Expr.Binary expr) {
        boolean isOr = expr.op().type() == TokenType.OR;
        // JumpIfFalse consumes the left operand. OR skips the right side on truth.
        if (isOr) emit(Instruction.Invert.INSTANCE);
        int skipRight = emitJump(new Instruction.JumpIfFalse(-1));
        visit(expr.rhs());
        // Normalize the result to a Haru boolean, even for numbers and references.
        emit(Instruction.Invert.INSTANCE);
        emit(Instruction.Invert.INSTANCE);
        int end = emitJump(new Instruction.Jump(-1));
        patchJump(skipRight);
        emit(new Instruction.PushConst(isOr ? Value.TRUE : Value.FALSE));
        patchJump(end);
    }

    @Override
    public void visitUnary(Expr.@NotNull Unary expr) {
        visit(expr.rhs());

        if (expr.op().type() == TokenType.PLUS) return;

        emit(switch (expr.op().type()) {
            case MINUS -> Instruction.Negate.INSTANCE;
            case NOT -> Instruction.Invert.INSTANCE;
            default -> throw new IllegalStateException("Unknown unary operator: " + expr.op().lexeme());
        });
    }

    @Override
    public void visitLine(Stmt.@NotNull Line stmt) {
        for (Expr expr : stmt.items()) {
            visit(expr);
        }
        emit(new Instruction.Line(stmt.items().size()));
    }

    @Override
    public void visitSystem(Stmt.@NotNull System stmt) {
        if (stmt.lines().size() == 1) {
            var parallelSpan = stmt.parallel().span();
            diagnosticCollector.warn("System with single line", parallelSpan);
            diagnosticCollector.hint("Consider replacing system with line (remove 'parallel' and block)", parallelSpan);
        }

        int[] argcs = new int[stmt.lines().size()];
        int i = 0;
        for (Stmt.Line line : stmt.lines()) {
            argcs[i++] = line.items().size();
            for (Expr item : line.items()) visit(item);
        }
        emit(new Instruction.ParallelLines(argcs));
    }

    @Override
    public void visitDeclaration(Stmt.@NotNull Declaration stmt) {
        if (uniqueVariable(stmt.name())) {
            visit(stmt.value());
            int slot = slots.size();
            slots.put(stmt.name().lexeme(), slot);
            emit(new Instruction.Store(slot));
        }
    }

    @Override
    public void visitExport(Stmt.@NotNull Export stmt) {
        if (uniqueExport(stmt.name())) {
            exports.put(stmt.name().lexeme(), packValue(stmt.value()));
        }
    }

    @Override
    public void visitExternal(Stmt.@NotNull Extern stmt) {
        for (Token name : stmt.names()) {
            if (uniqueVariable(name)) {
                slots.put(name.lexeme(), slots.size());
            }
        }
    }

    @Override
    public void visitIf(Stmt.@NotNull If stmt) {
        visit(stmt.cond());
        int jumpToElse = emitJump(new Instruction.JumpIfFalse(-1));
        compileBlock(stmt.then());

        if (stmt.orElse() == null) {
            patchJump(jumpToElse);
        } else {
            int jumpToEnd = emitJump(new Instruction.Jump(-1));
            patchJump(jumpToElse);
            compileBlock(stmt.orElse());
            patchJump(jumpToEnd);
        }
    }

    private void compileBlock(Stmt.@NotNull Block block) {
        for (Stmt stmt : block.stmts()) {
            visit(stmt);
        }
    }

    private int emitJump(Instruction jump) {
        emit(jump);
        return instructions.size() - 1;
    }

    private void patchJump(int index) {
        int target = instructions.size();
        instructions.set(index, switch (instructions.get(index)) {
            case Instruction.Jump ignored -> new Instruction.Jump(target);
            case Instruction.JumpIfFalse ignored -> new Instruction.JumpIfFalse(target);
            default -> throw new IllegalStateException("Not a jump at " + index);
        });
    }

    private void emit(Instruction instruction) {
        instructions.add(instruction);
    }

    private Value packValue(Expr.Literal literal) {
        return switch (literal.value()) {
            case Double d -> Value.number(d);
            case String s -> Value.literalRef(addLiteral(s));
            case ParsedText text -> {
                checkPlaceholders(text.text(), literal.span());
                yield Value.textRef(addTextPart(text));
            }
            case null -> Value.nullValue();
            default -> throw new IllegalArgumentException("Unknown literal type: " + literal.value().getClass());
        };
    }

    private boolean uniqueVariable(@NotNull Token tok) {
        if (slots.containsKey(tok.lexeme())) {
            diagnosticCollector.error("Variable '" + tok.lexeme() + "' already defined", tok.span());
            compilationFailed = true;
            return false;
        }
        return true;
    }

    private boolean uniqueExport(@NotNull Token tok) {
        if (exports.containsKey(tok.lexeme())) {
            diagnosticCollector.error("Export '" + tok.lexeme() + "' already defined", tok.span());
            compilationFailed = true;
            return false;
        }
        return true;
    }

    private record PendingBlock(Stmt.Block body, int slotCount) {
    }

    private record DoSite(int index, Stmt.Do call, int slotCount) {
    }
}

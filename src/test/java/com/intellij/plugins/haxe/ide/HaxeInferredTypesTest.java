package com.intellij.plugins.haxe.ide;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.plugins.haxe.HaxeToolkitLightFixtureTestCase;
import com.intellij.plugins.haxe.ide.inspections.resolve.HaxeUnresolvedSymbolInspection;
import com.intellij.openapi.application.WriteAction;
import com.intellij.plugins.haxe.lang.psi.HaxeReferenceExpression;
import com.intellij.plugins.haxe.model.evaluator.HaxeCallExpressionEvaluatorCacheService;
import com.intellij.plugins.haxe.model.evaluator.HaxeExpressionEvaluatorCacheService;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.impl.PsiModificationTrackerImpl;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.psi.util.PsiTreeUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@DisplayName("Annotation: inferred types")
public class HaxeInferredTypesTest extends HaxeToolkitLightFixtureTestCase {
  private static final String FUTURE = """
    class Future<T> {
      public function new() {}
      public static function withValue<T>(value:T):Future<T> return new Future<T>();
    }
    """;

  @Override
  protected String getBasePath() {
    return "";
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(HaxeInspectionTestTools.semanticInspections(null));
    myFixture.enableInspections(HaxeUnresolvedSymbolInspection.class);
    myFixture.addFileToProject("Dict.hx", """
      class Dict<V> {
        public function new() {}
        public function get(key:String):Null<V> return null;
        public function set(key:String, value:V):Void {}
        public function pairs():Array<{key:String, value:V}> return [];
      }
      """);
  }

  @Test
  @DisplayName("structures that hold the type parameters of their class or method")
  public void testStructuresHoldingTypeParameters() {
    assertOnlyNopeIsUnknown("for (pair in d.pairs()) { pair.value.copy(); pair.value.nope(); pair.key.length; }", "d:Dict<Array<Int>>");
    assertOnlyNopeIsUnknown("for (pair in d.pairs()) { d.set(pair.key, pair.value.copy()); pair.value.nope; }", "d:Dict<Array<Int>>");
    assertOnlyNopeIsUnknown("""
                              for (outer in orderBy(d.pairs(), (a, b) -> a.key.length - b.key.length))
                                for (inner in orderBy(outer.value.pairs(), (a, b) -> a.key.length - b.key.length))
                                  inner.value.nope;
                              """, "d:Dict<Dict<String>>");
  }

  @Test
  @DisplayName("a nullable type parameter bound to a nullable type")
  public void testNullableOfNullable() {
    assertOnlyNopeIsUnknown("var name = d.get('a'); if (name != null && name.length > 0) name.nope;", "d:Dict<Null<String>>");
    assertOnlyNopeIsUnknown("var hook = m.get(1); if (hook != null && hook.release != null) hook.release(); hook.nope;",
                            "m:Map<Int, Null<{?release:Void->Void}>>");
  }

  @Test
  @DisplayName("an array filled with push")
  public void testArrayFilledWithPush() {
    assertOnlyNopeIsUnknown("var rows = []; rows.push({kind: 'a', count: 1}); rows.sort((a, b) -> b.count - a.count); rows[0].nope;", "");
    assertOnlyNopeIsUnknown("var rows = []; rows.push('a'); rows.sort((a, b) -> b.length - a.nope);", "");
    assertOnlyNopeIsUnknown("var rows = []; rows.pop(); rows.push('a'); for (row in rows) trace(row.length, row.nope);", "");
    assertOnlyNopeIsUnknown(
      "var rows = []; for (p in all) { while (rows[0].x > p.x) rows.pop(); rows.push(p); } for (row in rows) trace(row.x, row.nope);",
      "all:Array<{x:Float}>");
    assertOnlyNopeIsUnknown("var names = new Map(); names.keys(); names.set('a', 'b'); trace(names.get('a').length, names.get('a').nope);", "");
  }

  @Test
  @DisplayName("elements read through an index accessor")
  public void testElementsReadThroughAnIndexAccessor() {
    assertOnlyNopeIsUnknown("var lists = c ? [v[0]] : [v[1], v[2]]; for (list in lists) { list.length; list.nope; }",
                            "c:Bool, v:haxe.ds.Vector<Array<Int>>");
  }

  @Test
  @DisplayName("a parenthesised conditional on a nullable value")
  public void testParenthesisedConditional() {
    assertOnlyNopeIsUnknown("(s == null ? '' : s).toLowerCase(); (s == null ? '' : s).nope;", "s:Null<String>");
    assertOnlyNopeIsUnknown("(s != null ? s : 'a').toLowerCase(); (s != null ? s : 'a').nope;", "?s:String");
  }

  @Test
  @DisplayName("a function whose body is a try that returns in every branch")
  public void testFunctionWithATryAsItsBody() {
    assertOnlyNopeIsUnknown("var f = function(c:Bool) try { return 'a'; } catch (e:Dynamic) { return 'b'; }; f(true).length; f(true).nope;", "");
    assertOnlyNopeIsUnknown("var f = (c:Bool) -> try { return 'a'; } catch (e:Dynamic) throw e; f(true).length; f(true).nope;", "");
  }

  @Test
  @DisplayName("lambdas typed by the function type they are returned or assigned as")
  public void testLambdasTypedByWhereTheyGo() {
    assertUnknown("""
                    typedef Handler = String->Void;
                    class Main {
                      static var handler:Handler;
                      static function returned():Array<String>->Void return names -> { Lambda.exists(names, name -> name.length > 0); names.nope; }
                      static function assigned() {
                        handler = name -> name.length;
                        var local:Handler = name -> name.nope;
                      }
                    }
                    """, "nope", "nope");
  }

  @Test
  @DisplayName("a constructor call without type arguments inside an assignment used as an argument")
  public void testConstructorCallInNestedAssignment() {
    assertOnlyNopeIsUnknown("""
                              var all = new Map<String, Map<String, Int>>();
                              var one = all.get('a');
                              if (one == null) all.set('a', one = new Map());
                              one.set('b', 1);
                              one.nope;
                              """, "");
  }

  @Test
  @DisplayName("a Dynamic argument leaves the choice to the expected type")
  public void testDynamicArgumentAndExpectedType() {
    assertEquals(List.of(), errorsIn(FUTURE + """
      class Main {
        static function use(future:Future<String>) {}
        static function returned(type:Class<Dynamic>):Future<String> return Future.withValue(Type.createInstance(type, []));
        static function assigned(value:Dynamic) {
          var future:Future<String> = Future.withValue(value);
          future = Future.withValue(value);
          use(Future.withValue(value));
        }
      }
      """));
    assertEquals(List.of("Incompatible type: Future<Dynamic> should be Future<String>"), errorsIn(FUTURE + """
      class Main {
        static function returned(future:Future<Dynamic>):Future<String> {
          return future;
        }
      }
      """));
    assertEquals(List.of("Incompatible type: Future<Int> should be Future<String>"), errorsIn(FUTURE + """
      class Main {
        static function returned(value:Int):Future<String> {
          return Future.withValue(value);
        }
      }
      """));
  }

  @Test
  @DisplayName("a lambda's parameter finds its own method, not the extension every enum has")
  public void testMethodNamedLikeAnEnumExtension() {
    assertFoundInEveryOrder(List.of("x.equals"), """
      class Binding { public function equals(other:Binding):Bool return false; }
      class Main {
        var bindings:Array<Binding>;
        static function rename(bindings:Array<Binding>):Array<Binding> return bindings;
        function f(kept:Array<Binding>) {
          for (binding in rename(kept))
            if (!Lambda.exists(bindings, x -> x.equals(binding))) trace(binding);
        }
      }
      """);
  }

  @Test
  @DisplayName("a lambda's parameter typed from an array comprehension in the same call")
  public void testLambdaParameterFromAnArrayComprehension() {
    assertFoundInEveryOrder(List.of("x.group", "m.group"), """
      class Match { public function group(n:Int):String return ""; }
      class Pattern { public function new() {} public function matches(s:String):Array<Match> return []; }
      class Main {
        static final WORD = new Pattern();
        static function groupBy<T>(items:Array<T>, key:T->String, ?keyOf:String->String):Array<{key:String, items:Array<T>}> return [];
        static function f(source:String, known:Map<String, String>) {
          for (group in groupBy([for (x in WORD.matches(source)) if (known.exists(x.group(2))) x], x -> x.group(1)))
            trace([for (m in group.items) known.get(m.group(2))]);
        }
      }
      """);
  }

  @Test
  @DisplayName("the type parameter of a method inside the structure it returns")
  public void testStructureReturnedByAGenericMethod() {
    assertFoundInEveryOrder(List.of("one(m).items[0].hit", "kept.items[0].hit", "many(m)[0].items[0].hit", "each.item.hit", "outside(m)[0].items[0].hit"), """
      class Match { public function hit():Void {} }
      function outside<T>(item:T):Array<{items:Array<T>}> return [{items: [item]}];
      class Main {
        static function one<T>(item:T):{items:Array<T>} return {items: [item]};
        static function many<T>(item:T):Array<{items:Array<T>}> return [one(item)];
        static function pairs<T>(item:T):Array<{item:T}> return [{item: item}];
        static function f(m:Match) {
          outside(m)[0].items[0].hit();
          one(m).items[0].hit();
          var kept = one(m);
          kept.items[0].hit();
          many(m)[0].items[0].hit();
          for (each in pairs(m)) each.item.hit();
        }
      }
      """);
  }

  private void assertFoundInEveryOrder(List<String> names, String source) {
    PsiFile file = myFixture.configureByText("Main.hx", source);
    List<HaxeReferenceExpression> references = new ArrayList<>(PsiTreeUtil.findChildrenOfType(file, HaxeReferenceExpression.class));
    for (int order = 0; order < 24; order++) {
      Collections.shuffle(references, new Random(order));
      WriteAction.run(() -> ((PsiModificationTrackerImpl)PsiModificationTracker.getInstance(getProject())).incCounter());
      myFixture.getPsiManager().dropPsiCaches();
      getProject().getService(HaxeCallExpressionEvaluatorCacheService.class).clearCaches();
      getProject().getService(HaxeExpressionEvaluatorCacheService.class).clearCaches();
      for (HaxeReferenceExpression reference : references) {
        PsiElement target = reference.resolve();
        if (names.contains(reference.getText())) {
          assertNotNull(target, reference.getText() + ", order " + order);
          assertEquals(file, target.getContainingFile(), reference.getText() + ", order " + order);
        }
      }
    }
  }

  @Test
  @DisplayName("a variable's type is its own, whatever its reader expects")
  public void testReaderDoesNotDecideTheTypeOfAVariable() {
    for (String read : List.of("t.kept = t.own;", "kept = own;", "var local = [A => 'a']; kept = local;")) {
      myFixture.configureByText("Main.hx", """
        enum Letter { A; B; }
        class Main {
          var own = [A => 'a', B => 'b'];
          var kept:Map<EnumValue, String>;
          function f(t:Main) { %s }
        }
        """.formatted(read));
      List<String> errors = myFixture.doHighlighting(HighlightSeverity.ERROR).stream().map(HighlightInfo::getDescription).toList();
      assertEquals(List.of("Incompatible type: haxe.ds.Map<Letter, String> should be Map<EnumValue, String>"), errors, read);
    }
  }

  @Test
  @DisplayName("the same code gets the same answer every time")
  public void testSameAnswerEveryTime() {
    String source = """
      // round %d
      class Tag { public var active:Bool; }
      class Entry {
        public final tag:Tag;
        public final level:Int;
        public function new(tag:Tag, level:Int) { this.tag = tag; this.level = level; }
      }
      class Main {
        public final entries:Array<Entry>;
        public function new(entries:Array<Entry>) { this.entries = entries; }
        public var activeEntries(get, never):Int;
        function get_activeEntries():Int { return Lambda.count(entries, x -> x.tag.active); }
        public var thirdLevelEntries(get, never):Int;
        function get_thirdLevelEntries():Int { return Lambda.count(entries, x -> x.level == 3); }
      }
      """;
    for (int round = 0; round < 40; round++) {
      assertUnknown(source.formatted(round));
    }
  }

  @Test
  @DisplayName("enum values imported through both their module and their type")
  public void testEnumValuesImportedTwice() {
    myFixture.addFileToProject("Shelf.hx", "class Shelf {} enum abstract ShelfEnd(String) { var Left; var Right; }");
    assertUnknown("""
                    import Shelf;
                    import Shelf.ShelfEnd;
                    class Main {
                      static function place(end:ShelfEnd) {}
                      static function main() {
                        for (book in [{end: Left, id: 'a'}, {end: Right, id: 'b'}]) { place(book.end); book.nope; }
                      }
                    }
                    """, "nope");
  }

  private void assertOnlyNopeIsUnknown(String statements, String parameters) {
    assertUnknown("""
                    class Main {
                      static function orderBy<T>(items:Array<T>, compare:T->T->Int):Array<T> return items;
                      static function f(%s) {
                        %s
                      }
                    }
                    """.formatted(parameters, statements), "nope");
  }

  private void assertUnknown(String source, String... names) {
    assertEquals(List.of(), errorsIn(source), source);
    List<String> unknown = myFixture.doHighlighting().stream()
      .filter(info -> "Unresolved symbol".equals(info.getDescription()))
      .map(HighlightInfo::getText)
      .toList();
    assertEquals(List.of(names), unknown, source);
  }

  private List<String> errorsIn(String source) {
    myFixture.configureByText("Main.hx", source);
    return myFixture.doHighlighting(HighlightSeverity.ERROR).stream().map(HighlightInfo::getDescription).toList();
  }
}

# Corpus Run Baseline

Each program is compiled from its main class with `javac -proc:none`, run on OpenJDK and as a native binary from `brolgac`, and the two are compared on stdout and exit code. Both run twice inside the sandbox container, so output that changes between runs is caught. `--check` runs with `--main`, so it covers the methods reachable from the main class, which are the methods the compiler lowers.

- JDK: `openjdk version "25.0.5.1" 2026-11-17`
- Container image: `ubuntu@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd`
- Timeout per run: 60 s

## Outcomes

| Source | Programs | pass | javac-fail | jvm-fail | compile-gap | compiler-crash | run-mismatch | run-crash | timeout | output-limit | container-fail | Not run |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| avian | 12 | 10 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| benchmarksgame | 7 | 7 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| are-we-fast-yet | 14 | 14 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| j2cl-integration | 130 | 130 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| commonmark-java | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| minimal-json | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| exp4j | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| snakeyaml-engine | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| commons-cli | 2 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| jbock | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| gson | 3 | 2 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| **total** | 173 | 169 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |

## Failures on Programs That `--check` Calls Clean

None.

## Programs Where `--check` and Compilation Disagree

None.

## avian

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| Integers | pass | 0 |  |
| Longs | compile-gap | 2 | error[UnresolvedMethod:Reflection]: Longs.main, line 83: Class.getMethod(String, Class[]) is not available |
| Floats | compile-gap | 2 | error[UnresolvedMethod:Reflection]: Floats.main, line 101: Class.getMethod(String, Class[]) is not available |
| Strings | pass | 0 |  |
| Collections | pass | 0 |  |
| Tree | pass | 0 |  |
| Enums | pass | 0 |  |
| Exceptions | pass | 0 |  |
| Switch | pass | 0 |  |
| Initializers | pass | 0 |  |
| StringBuilderTest | pass | 0 |  |
| FormatStrings | pass | 0 |  |

## benchmarksgame

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| nbody-1 | pass | 0 |  |
| nbody-2 | pass | 0 |  |
| nbody-3 | pass | 0 |  |
| nbody-4 | pass | 0 |  |
| nbody-5 | pass | 0 |  |
| spectralnorm-1 | pass | 0 |  |
| fannkuchredux-2 | pass | 0 |  |

## are-we-fast-yet

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| Bounce | pass | 0 |  |
| CD | pass | 0 |  |
| DeltaBlue | pass | 0 |  |
| Havlak | pass | 0 |  |
| Json | pass | 0 |  |
| List | pass | 0 |  |
| Mandelbrot | pass | 0 |  |
| NBody | pass | 0 |  |
| Permute | pass | 0 |  |
| Queens | pass | 0 |  |
| Richards | pass | 0 |  |
| Sieve | pass | 0 |  |
| Storage | pass | 0 |  |
| Towers | pass | 0 |  |

## j2cl-integration

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| abstractinnerclass | pass | 0 |  |
| alllongoperations | pass | 0 |  |
| argumentimplicitcasts | pass | 0 |  |
| arithmeticexception | pass | 0 |  |
| arraycastsinglesideeffect | pass | 0 |  |
| arrayinsertion | pass | 0 |  |
| arrayliteral | pass | 0 |  |
| arrayobjectcalls | pass | 0 |  |
| arrayofboxedtype | pass | 0 |  |
| arrayreadwrite | pass | 0 |  |
| assertsimple | pass | 0 |  |
| backwardbridgemethod | pass | 0 |  |
| binaryexpressions | pass | 0 |  |
| blockscoping | pass | 0 |  |
| breakstatement | pass | 0 |  |
| bridgemethods | pass | 0 |  |
| captures | pass | 0 |  |
| cascadedstaticinit | pass | 0 |  |
| castsenabled | pass | 0 |  |
| casttoprimitives | pass | 0 |  |
| circularcompiletimeconstant | pass | 0 |  |
| cloneable | pass | 0 |  |
| complexcascadingconstructor | pass | 0 |  |
| continuestatement | pass | 0 |  |
| cyclicclinits | pass | 0 |  |
| defaultinitvalue | pass | 0 |  |
| depsdeep | pass | 0 |  |
| depsshallow | pass | 0 |  |
| devirtualizedsupermethodcall | pass | 0 |  |
| dowhilestatement | pass | 0 |  |
| emptyclass | pass | 0 |  |
| emptyclasswithfields | pass | 0 |  |
| emptyclasswithparent | pass | 0 |  |
| enums | pass | 0 |  |
| enumspecialfunctions | pass | 0 |  |
| exceptionnotcaught | pass | 0 |  |
| exports | pass | 0 |  |
| externalunqualifiedstaticfield | pass | 0 |  |
| fieldmethodclasscollision | pass | 0 |  |
| fieldshadowing | pass | 0 |  |
| finallyblock | pass | 0 |  |
| flexibleconstructor | pass | 0 |  |
| foreachstatement | pass | 0 |  |
| forstatement | pass | 0 |  |
| gwtincompatible | pass | 0 |  |
| hasnosideeffects | pass | 0 |  |
| ifstatement | pass | 0 |  |
| implementsgenericinterface | pass | 0 |  |
| implicitparenthesis | pass | 0 |  |
| importinnerclass | pass | 0 |  |
| importsfullyqualified | pass | 0 |  |
| inlineinstancefieldinit | pass | 0 |  |
| innerclassinheritance | pass | 0 |  |
| innerclassinitorder | pass | 0 |  |
| instancecompiletimeconstant | pass | 0 |  |
| instanceinitorder | pass | 0 |  |
| instanceinnerclass | pass | 0 |  |
| instancequalifieronstaticfield | pass | 0 |  |
| interfaceabstractimpl | pass | 0 |  |
| interfacedevirtualize | pass | 0 |  |
| intersectiontype | pass | 0 |  |
| iteratormethodresolution | pass | 0 |  |
| j2ktjvminterop | pass | 0 |  |
| labeledstatement | pass | 0 |  |
| lambdas | pass | 0 |  |
| logging | pass | 0 |  |
| loggingstripped | pass | 0 |  |
| longimplicitcasts | pass | 0 |  |
| longoperationsinglesideeffect | pass | 0 |  |
| methodreferences | pass | 0 |  |
| multipleabstractparents | pass | 0 |  |
| multiplecatch | pass | 0 |  |
| multipleconstructors | pass | 0 |  |
| multipleroottypes | pass | 0 |  |
| narrowingprimitiveconversion | pass | 0 |  |
| nestedanonymousclass | pass | 0 |  |
| nestedgenericclass | pass | 0 |  |
| nestedtrycatch | pass | 0 |  |
| newinnerclasswithsameouter | pass | 0 |  |
| npecatch | pass | 0 |  |
| nullability | pass | 0 |  |
| numberchilddevirtualcalls | pass | 0 |  |
| numberdevirtualcalls | pass | 0 |  |
| numberobjectcalls | pass | 0 |  |
| objectchilddevirtualcalls | pass | 0 |  |
| objectdevirtualcalls | pass | 0 |  |
| optimizedenums | pass | 0 |  |
| overloadedmethods | pass | 0 |  |
| overwrittentypevariables | pass | 0 |  |
| packagecrosscall | pass | 0 |  |
| packageprivatemethods | pass | 0 |  |
| parallelhierarchies | pass | 0 |  |
| polymorphicclassmethods | pass | 0 |  |
| polymorphicinterfacemethods | pass | 0 |  |
| privatecrosscall | pass | 0 |  |
| protectedcrosscall | pass | 0 |  |
| recordclass | pass | 0 |  |
| returnimplicitcasts | pass | 0 |  |
| simplecascadingconstructor | pass | 0 |  |
| simpleliterals | pass | 0 |  |
| staticblocklocalvar | pass | 0 |  |
| staticcompiletimeconstant | pass | 0 |  |
| staticfieldcompoundassignment | pass | 0 |  |
| staticfieldinitializer | pass | 0 |  |
| staticfields | pass | 0 |  |
| staticinitorder | pass | 0 |  |
| staticinitsuper | pass | 0 |  |
| staticnestedclass | pass | 0 |  |
| strictequality | pass | 0 |  |
| stringconversion | pass | 0 |  |
| stringdevirtualcalls | pass | 0 |  |
| stringescapecodes | pass | 0 |  |
| subclassgenericclass | pass | 0 |  |
| supercallnondefault | pass | 0 |  |
| superfieldaccess | pass | 0 |  |
| supermethodcall | pass | 0 |  |
| switchexpression | pass | 0 |  |
| switchstatement | pass | 0 |  |
| synchronizedblock | pass | 0 |  |
| ternaryexpression | pass | 0 |  |
| trywithresource | pass | 0 |  |
| typewildcards | pass | 0 |  |
| unaryexpressions | pass | 0 |  |
| underflowoverflowconversion | pass | 0 |  |
| unusedmultiexpressionreturn | pass | 0 |  |
| varargs | pass | 0 |  |
| variables | pass | 0 |  |
| whilestatement | pass | 0 |  |
| wideningfloatconversion | pass | 0 |  |
| wideningprimitiveconversion | pass | 0 |  |

## commonmark-java

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| RenderMarkdown | pass | 0 |  |

## minimal-json

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| JsonRoundTrip | pass | 0 |  |

## exp4j

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| EvaluateExpressions | pass | 0 |  |

## snakeyaml-engine

| Program | Outcome | Modes passed | Check findings | Detail |
| --- | --- | --- | --- | --- |
| YamlRoundTrip | pass | opt, unopt, jit, gc-stress | 0 |  |

## commons-cli

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| ParseOptions | pass | 0 |  |
| TypedOptions | compile-gap | 3 | error[UnresolvedMethod:ClassLookup]: org.apache.commons.cli.Converter.<clinit>, line 47: Class.forName(String) is not available |

## jbock

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| ParseCommand | pass | 0 |  |

## gson

| Program | Outcome | Check findings | Detail |
| --- | --- | --- | --- |
| StreamJson | pass | 0 |  |
| TreeJson | pass | 0 |  |
| MapObject | compile-gap | 113 | error[UnresolvedClass:Reflection]: com.google.gson.FieldAttributes.<init>, line 44: java.lang.reflect.Field is not available |

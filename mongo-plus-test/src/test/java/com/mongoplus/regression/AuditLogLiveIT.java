package com.mongoplus.regression;

import com.mongoplus.logging.*;
import com.mongoplus.logging.log4j2.*;
import com.mongoplus.logging.log4j.Log4jImpl;
import com.mongoplus.logging.stdout.StdOutImpl;
import com.mongoplus.logging.nologging.NoLoggingImpl;
import com.mongoplus.logging.commons.JakartaCommonsLoggingImpl;
import com.mongoplus.logging.slf4j.Slf4jImpl;
import com.mongoplus.logging.jdk14.Jdk14LoggingImpl;
import com.mongoplus.proxy.LogProxy;
import com.mongoplus.cache.global.ListenerCache;
import com.mongoplus.listener.business.LogListener;
import com.mongoplus.model.command.*;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.apache.logging.log4j.LogManager;
import org.junit.jupiter.api.*;
import org.bson.Document;
import java.io.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AuditLogLiveIT extends Live {
    static final String loggerName="mp.regression";
    final ListAppender<ILoggingEvent> logback=new ListAppender<>();
    final ByteArrayOutputStream messages=new ByteArrayOutputStream();
    final java.util.logging.Logger jul=java.util.logging.Logger.getLogger(loggerName);
    final java.util.logging.StreamHandler handler=new java.util.logging.StreamHandler(messages,new java.util.logging.SimpleFormatter());

    @BeforeAll void hook(){
        var l=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(loggerName);
        logback.start();l.setLevel(ch.qos.logback.classic.Level.TRACE);l.setAdditive(false);l.addAppender(logback);
        handler.setLevel(java.util.logging.Level.ALL);
        jul.setLevel(java.util.logging.Level.ALL);jul.setUseParentHandlers(false);jul.addHandler(handler);
        var legacy=org.apache.log4j.Logger.getLogger(loggerName);
        legacy.setLevel(org.apache.log4j.Level.TRACE);
        legacy.addAppender(new org.apache.log4j.WriterAppender(new org.apache.log4j.PatternLayout("%m%n"),messages));
    }

    @TestFactory List<DynamicTest> adapters(){
        List<DynamicTest> tests=new ArrayList<>();
        var log4j=LogManager.getLogger(loggerName);
        for(Log log:List.of(new Slf4jImpl(loggerName),new StdOutImpl(loggerName),new Jdk14LoggingImpl(loggerName),
                new JakartaCommonsLoggingImpl(loggerName),new Log4jImpl(loggerName),new NoLoggingImpl(loggerName),
                new Log4j2Impl(loggerName),new Log4j2LoggerImpl(log4j),
                new Log4j2AbstractLoggerImpl((org.apache.logging.log4j.spi.AbstractLogger)log4j),
                new LogProxy(new StdOutImpl(loggerName)))){
            for(var m:Log.class.getDeclaredMethods()){
                var target=api(log.getClass(),m.getName(),m.getParameterTypes());
                tests.add(test(key(target),target,()->run(log,m)));
            }
        }
        for(var m:methods(LogFactory.class,"getLog useCustomLogging useSlf4jLogging useCommonsLogging useLog4J2Logging useJdkLogging useStdOutLogging useNoLogging")){
            tests.add(test(key(m),m,()->{
                try{
                    LogFactory.useSlf4jLogging();
                    var args=new ArrayList<Object>();
                    if(m.getParameterCount()>0)args.add(m.getName().equals("useCustomLogging")?StdOutImpl.class:
                            m.getParameterTypes()[0]==String.class?loggerName:AuditLogLiveIT.class);
                    var log=(Log)invoke(m,null,args);
                    if(log==null)log=LogFactory.getLog(loggerName);
                    assertEquals(switch(m.getName()){
                        case "useCustomLogging","useStdOutLogging" -> StdOutImpl.class;
                        case "useJdkLogging" -> Jdk14LoggingImpl.class;
                        case "useNoLogging" -> NoLoggingImpl.class;
                        case "useLog4J2Logging" -> Log4j2Impl.class;
                        case "useCommonsLogging" -> JakartaCommonsLoggingImpl.class;
                        default -> Slf4jImpl.class;
                    },log.getClass());
                    var actual=mapper.getById("r3");
                    log.info(wire("find").toJson());
                    assertEquals(raw.find(new Document("_id","r3")).first(),ReadLiveIT.document(actual));
                }finally{LogFactory.useSlf4jLogging();}
            }));
        }
        return tests;
    }

    void run(Log log,Method m)throws Throwable{
        var actual=mapper.getById("r2");
        String event="find "+wire("find").getString("find")+" "+actual.id;
        var args=new ArrayList<Object>();
        if(m.getParameterCount()>0)args.add(event);
        if(m.getParameterCount()>=2)args.add(new IllegalStateException("fixture"));
        if(m.getParameterCount()==3)args.add(new IllegalArgumentException("fixture"));
        logback.list.clear();messages.reset();
        var prevOut=System.out;var prevErr=System.err;
        try(var out=new PrintStream(messages)){
            System.setOut(out);System.setErr(out);
            var returned=invoke(m,log,args);
            if(m.getParameterCount()==0)assertEquals(!(log instanceof NoLoggingImpl),returned);
            else{
                handler.flush();
                boolean found=messages.toString().contains(event)||logback.list.stream().anyMatch(e->e.getMessage().contains(event));
                assertEquals(!(log instanceof NoLoggingImpl),found);
            }
        } finally {System.setOut(prevOut);System.setErr(prevErr);}
        assertEquals(raw.find(new Document("_id","r2")).first(),ReadLiveIT.document(actual));
    }

    @TestFactory List<DynamicTest> listeners(){
        var tests=new ArrayList<DynamicTest>();
        for(boolean async:List.of(false,true))for(boolean shell:List.of(false,true)){
            tests.add(test("log-"+shell+"-"+async,api(LogListener.class,"commandStarted",CommandStarted.class),()->{
                var logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger("com.mongoplus.mapper");
                logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
                var capture=new ListAppender<ILoggingEvent>();
                capture.list=new java.util.concurrent.CopyOnWriteArrayList<>();capture.start();logger.addAppender(capture);
                var listener=new LogListener(shell,async);
                ListenerCache.listeners.add(listener);
                try{
                    var actual=mapper.list(Document.class);
                    wire("find");
                    for(int n=0;n<100&&capture.list.size()<2;n++)Thread.sleep(20);
                    assertTrue(capture.list.stream().anyMatch(e->e.getMessage().contains(name)));
                    assertTrue(capture.list.stream().anyMatch(e->e.getMessage().contains("Total")&&e.getMessage().endsWith("4")));
                    cover(api(LogListener.class,"commandSucceeded",CommandSucceeded.class));
                    assertEquals(raw.find().into(new ArrayList<>()),actual);
                }finally{
                    ListenerCache.listeners.remove(listener);
                    logger.detachAppender(capture);capture.stop();
                }
            }));
        }
        return tests;
    }
}
